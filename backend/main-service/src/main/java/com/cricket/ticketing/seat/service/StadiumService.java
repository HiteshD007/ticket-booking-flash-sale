package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.ConflictException;
import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.seat.dto.AdminStadiumResponse;
import com.cricket.ticketing.seat.dto.CreateStadiumRequest;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.entity.BlockEntity;
import com.cricket.ticketing.seat.entity.StadiumEntity;
import com.cricket.ticketing.seat.repository.BlockRepository;
import com.cricket.ticketing.seat.repository.MatchSeatRepository;
import com.cricket.ticketing.seat.repository.SeatRepository;
import com.cricket.ticketing.seat.repository.StadiumRepository;
import com.cricket.ticketing.seat.repository.StandRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class StadiumService {

    private final StadiumRepository stadiums;
    private final BlockRepository blocks;
    private final SeatRepository seats;
    private final StandRepository stands;
    private final MatchSeatRepository matchSeats;

    public StadiumService(StadiumRepository stadiums, BlockRepository blocks, SeatRepository seats,
                          StandRepository stands, MatchSeatRepository matchSeats) {
        this.stadiums = stadiums;
        this.blocks = blocks;
        this.seats = seats;
        this.stands = stands;
        this.matchSeats = matchSeats;
    }

    /** Capacity starts at 0; the layout import sets it. */
    @Transactional
    public StadiumResponse create(CreateStadiumRequest req) {
        StadiumEntity saved = stadiums.save(new StadiumEntity(req.name(), req.country(), req.state(), 0));
        return StadiumResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<AdminStadiumResponse> list() {
        Set<UUID> withMatches = matchSeats.findStadiumIdsWithMatches();
        return stadiums.findAllByOrderByName().stream()
                .map(s -> AdminStadiumResponse.from(s, withMatches.contains(s.getId()))).toList();
    }

    /** Name and place only; the seats change through LayoutService. */
    @Transactional
    public StadiumResponse update(UUID stadiumId, CreateStadiumRequest req) {
        StadiumEntity stadium = stadiums.findById(stadiumId).orElseThrow(() -> NotFoundException.of("Stadium", stadiumId));
        stadium.update(req.name(), req.country(), req.state());
        return StadiumResponse.from(stadium);
    }

    @Transactional
    public void delete(UUID stadiumId) {
        lock(stadiumId);   // 404 if unknown
        if (matchSeats.existsForStadium(stadiumId)) {
            throw new ConflictException("STADIUM_IN_USE", "This stadium has matches, so it can't be deleted");
        }
        seats.deleteByStadiumId(stadiumId);
        blocks.deleteByStadiumId(stadiumId);
        stands.deleteByStadiumId(stadiumId);
        stadiums.deleteInBulk(stadiumId);
    }

    /** Held until the caller's transaction ends. Makes "is it free?" and the change after it one step. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID stadiumId) {
        stadiums.lock(stadiumId).orElseThrow(() -> NotFoundException.of("Stadium", stadiumId));
    }

    /** Public: the match module uses this to check a stadium before creating a match. */
    @Transactional(readOnly = true)
    public StadiumResponse get(UUID stadiumId) {
        return stadiums.findById(stadiumId)
                .map(StadiumResponse::from)
                .orElseThrow(() -> NotFoundException.of("Stadium", stadiumId));
    }

    /** Names for a whole page of matches, in one query (avoids N+1). */
    @Transactional(readOnly = true)
    public Map<UUID, String> names(Collection<UUID> stadiumIds) {
        return stadiums.findAllById(stadiumIds).stream().collect(Collectors.toMap(StadiumEntity::getId, StadiumEntity::getName));
    }

    /** Public: lets the match module validate a sale's blocks (D-020). */
    @Transactional(readOnly = true)
    public Set<UUID> blockIds(UUID stadiumId) {
        return blocks.findAllByStadiumId(stadiumId).stream().map(BlockEntity::getId).collect(Collectors.toSet());
    }

    /** Number of seat_index slots (0 … n-1), active or not. */
    @Transactional(readOnly = true)
    public int seatCount(UUID stadiumId) {
        return Math.toIntExact(seats.countByStadiumId(stadiumId));
    }
}
