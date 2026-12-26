package com.cricket.ticketing.booking.service;

import com.cricket.ticketing.booking.dto.SalesStatsResponse;
import com.cricket.ticketing.booking.dto.SalesStatsResponse.Block;
import com.cricket.ticketing.booking.repository.SalesStatsRepository;
import com.cricket.ticketing.common.exception.NotFoundException;
import com.cricket.ticketing.common.replica.FromReplica;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
public class SalesStatsService {

    private final SalesStatsRepository stats;

    SalesStatsService(SalesStatsRepository stats) {
        this.stats = stats;
    }

    /** Reads every seat of the match, so it runs on the replica and can't slow down checkout. */
    @FromReplica
    public SalesStatsResponse forMatch(UUID matchId) {
        List<Block> blocks = stats.byBlock(matchId);
        if (blocks.isEmpty()) throw NotFoundException.of("Match", matchId);
        return new SalesStatsResponse(matchId,
                blocks.stream().mapToLong(Block::seats).sum(),
                blocks.stream().mapToLong(Block::sold).sum(),
                blocks.stream().mapToLong(Block::blocked).sum(),
                blocks.stream().map(Block::revenue).reduce(BigDecimal.ZERO, BigDecimal::add),
                blocks);
    }
}
