package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.seat.dto.LayoutImportRequest;
import com.cricket.ticketing.seat.dto.LayoutResponse;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.entity.*;
import com.cricket.ticketing.seat.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class LayoutService {

    static final int MAX_SEATS = 200_000;

    private final StadiumRepository stadiums;
    private final StandRepository stands;
    private final BlockRepository blocks;
    private final SeatRepository seats;
    private final MatchSeatRepository matchSeats;

    public LayoutService(StadiumRepository stadiums, StandRepository stands, BlockRepository blocks,
                         SeatRepository seats, MatchSeatRepository matchSeats) {
        this.stadiums = stadiums;
        this.stands = stands;
        this.blocks = blocks;
        this.seats = seats;
        this.matchSeats = matchSeats;
    }

    /** One flat query ordered by seat_index, grouped in memory into stand → block → row → seat. */
    @Transactional(readOnly = true)
    public LayoutResponse getLayout(UUID stadiumId) {
        StadiumEntity stadium = stadiums.findById(stadiumId)
                .orElseThrow(() -> NotFoundException.of("Stadium", stadiumId));
        List<SeatLayoutRow> rows = seats.findLayoutRows(stadiumId);

        // LinkedHashMap keeps first-seen order, which follows seat_index (the import order).
        Map<UUID, StandBuilder> standMap = new LinkedHashMap<>();
        for (SeatLayoutRow r : rows) {
            standMap.computeIfAbsent(r.standId(), id -> new StandBuilder(r))
                    .blocks.computeIfAbsent(r.blockId(), id -> new BlockBuilder(r))
                    .rows.computeIfAbsent(r.rowLabel(), l -> new ArrayList<>())
                    .add(new LayoutResponse.Seat(r.seatIndex(), r.seatNumber(), r.seatType(), r.active()));
        }

        List<LayoutResponse.Stand> standList = standMap.values().stream().map(StandBuilder::build).toList();
        return new LayoutResponse(stadium.getId(), stadium.getName(), stadium.getLayoutVersion(),
                stadium.getTotalCapacity(), rows.size(), standList);
    }

    /**
     * Replaces the whole layout and assigns seat_index 0…N-1 in payload order.
     * Refused once any match exists on the stadium: seat_index is then published (CDN, clients,
     * match_seats) and must never change (D-008).
     */
    @Transactional
    public StadiumResponse importLayout(UUID stadiumId, LayoutImportRequest req) {
        StadiumEntity stadium = stadiums.findById(stadiumId)
                .orElseThrow(() -> NotFoundException.of("Stadium", stadiumId));
        stadiums.lock(stadiumId);   // a match created right now would copy half a layout
        if (matchSeats.existsForStadium(stadiumId)) {
            throw new ConflictException("LAYOUT_IN_USE",
                    "Stadium " + stadiumId + " already has matches; its layout can't change");
        }
        validate(req);

        // Children first, because of the FKs. Bulk deletes: one statement each.
        seats.deleteByStadiumId(stadiumId);
        blocks.deleteByStadiumId(stadiumId);
        stands.deleteByStadiumId(stadiumId);

        List<SeatEntity> newSeats = new ArrayList<>();
        int seatIndex = 0;
        for (var s : req.stands()) {
            StandEntity stand = stands.save(new StandEntity(stadium, s.name(), s.gateNumber()));
            for (var b : s.blocks()) {
                BlockEntity block = blocks.save(new BlockEntity(stand, b.tier(), b.code(), b.covered()));
                for (var row : b.rows()) {
                    Map<Integer, SeatEntity.SeatType> special = specialSeats(row);
                    for (int n = 1; n <= row.seatCount(); n++) {
                        SeatEntity.SeatType type = special.getOrDefault(n, SeatEntity.SeatType.STANDARD);
                        newSeats.add(new SeatEntity(block, row.label(), n, seatIndex++, type));
                    }
                }
            }
        }
        seats.saveAll(newSeats);   // JDBC-batched (hibernate.jdbc.batch_size): ~N/500 round trips, not N

        stadium.onLayoutImported(newSeats.size());   // every imported seat starts active
        return StadiumResponse.from(stadium);        // dirty checking saves the stadium at commit
    }

    /** Rules the annotations can't express (uniqueness, cross-field). Checked before deleting anything. */
    private static void validate(LayoutImportRequest req) {
        Set<String> standNames = new HashSet<>();
        int total = 0;
        for (var s : req.stands()) {
            if (!standNames.add(s.name())) {
                throw new BusinessRuleException("DUPLICATE_STAND", "Stand name repeated: " + s.name());
            }
            Set<String> codes = new HashSet<>();
            for (var b : s.blocks()) {
                if (!codes.add(b.code())) {
                    throw new BusinessRuleException("DUPLICATE_BLOCK", "Block code repeated in stand " + s.name() + ": " + b.code());
                }
                Set<String> labels = new HashSet<>();
                for (var row : b.rows()) {
                    if (!labels.add(row.label())) {
                        throw new BusinessRuleException("DUPLICATE_ROW", "Row repeated in block " + b.code() + ": " + row.label());
                    }
                    if (row.specialSeats() != null) {
                        for (var sp : row.specialSeats()) {
                            if (sp.number() > row.seatCount()) {
                                throw new BusinessRuleException("SPECIAL_SEAT_OUT_OF_RANGE",
                                        "Block " + b.code() + " row " + row.label() + " has no seat " + sp.number());
                            }
                        }
                    }
                    total += row.seatCount();
                }
            }
        }
        if (total > MAX_SEATS) {
            throw new BusinessRuleException("LAYOUT_TOO_LARGE", "Layout has " + total + " seats; max is " + MAX_SEATS);
        }
    }

    private static Map<Integer, SeatEntity.SeatType> specialSeats(LayoutImportRequest.RowInput row) {
        Map<Integer, SeatEntity.SeatType> m = new HashMap<>();
        if (row.specialSeats() != null) {
            row.specialSeats().forEach(sp -> m.put(sp.number(), sp.type()));
        }
        return m;
    }

    // Small mutable builders used only while grouping the flat rows.
    private static final class StandBuilder {
        final SeatLayoutRow first;
        final Map<UUID, BlockBuilder> blocks = new LinkedHashMap<>();
        StandBuilder(SeatLayoutRow first) { this.first = first; }
        LayoutResponse.Stand build() {
            return new LayoutResponse.Stand(first.standId(), first.standName(), first.gateNumber(),
                    blocks.values().stream().map(BlockBuilder::build).toList());
        }
    }

    private static final class BlockBuilder {
        final SeatLayoutRow first;
        final Map<String, List<LayoutResponse.Seat>> rows = new LinkedHashMap<>();
        BlockBuilder(SeatLayoutRow first) { this.first = first; }
        LayoutResponse.Block build() {
            return new LayoutResponse.Block(first.blockId(), first.blockCode(), first.tier(), first.covered(),
                    rows.entrySet().stream().map(e -> new LayoutResponse.Row(e.getKey(), e.getValue())).toList());
        }
    }
}
