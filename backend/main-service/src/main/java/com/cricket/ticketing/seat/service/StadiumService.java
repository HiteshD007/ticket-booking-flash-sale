package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.seat.dto.CreateStadiumRequest;
import com.cricket.ticketing.seat.dto.StadiumResponse;
import com.cricket.ticketing.seat.entity.BlockEntity;
import com.cricket.ticketing.seat.entity.StadiumEntity;
import com.cricket.ticketing.seat.repository.BlockRepository;
import com.cricket.ticketing.seat.repository.SeatRepository;
import com.cricket.ticketing.seat.repository.StadiumRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class StadiumService {

    private final StadiumRepository stadiums;
    private final BlockRepository blocks;
    private final SeatRepository seats;

    public StadiumService(StadiumRepository stadiums, BlockRepository blocks, SeatRepository seats) {
        this.stadiums = stadiums;
        this.blocks = blocks;
        this.seats = seats;
    }

    /** Capacity starts at 0; the layout import sets it. */
    @Transactional
    public StadiumResponse create(CreateStadiumRequest req) {
        StadiumEntity saved = stadiums.save(new StadiumEntity(req.name(), req.country(), req.state(), 0));
        return StadiumResponse.from(saved);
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
