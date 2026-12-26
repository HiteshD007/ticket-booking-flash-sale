package com.cricket.ticketing.seat.service;

import com.cricket.ticketing.common.exception.BusinessRuleException;
import com.cricket.ticketing.seat.dto.BlockPriceView;
import com.cricket.ticketing.seat.entity.BlockEntity;
import com.cricket.ticketing.seat.entity.MatchBlockPriceEntity;
import com.cricket.ticketing.seat.repository.BlockRepository;
import com.cricket.ticketing.seat.repository.MatchBlockPriceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Base price per block per match (D-013). The sale discount is applied by the match module. */
@Service
public class BlockPriceService {

    private final MatchBlockPriceRepository prices;
    private final BlockRepository blocks;

    public BlockPriceService(MatchBlockPriceRepository prices, BlockRepository blocks) {
        this.prices = prices;
        this.blocks = blocks;
    }

    @Transactional(readOnly = true)
    public List<BlockPriceView> getPrices(UUID matchId) {
        return prices.findAllByMatchId(matchId).stream()
                .map(p -> new BlockPriceView(p.getBlock().getId(), p.getBlock().getBlockCode(),
                        p.getBlock().getStand().getName(), p.getBlock().getTier(), p.getPrice()))
                .toList();
    }

    /** Upsert: blocks not in the map keep their current price. Every block must belong to the match's stadium. */
    @Transactional
    public List<BlockPriceView> setPrices(UUID matchId, UUID stadiumId, Map<UUID, BigDecimal> newPrices) {
        Map<UUID, BlockEntity> stadiumBlocks = blocks.findAllByStadiumId(stadiumId).stream()
                .collect(Collectors.toMap(BlockEntity::getId, Function.identity()));
        Map<UUID, MatchBlockPriceEntity> existing = prices.findAllByMatchId(matchId).stream()
                .collect(Collectors.toMap(p -> p.getBlock().getId(), Function.identity()));

        newPrices.forEach((blockId, price) -> {
            BlockEntity block = stadiumBlocks.get(blockId);
            if (block == null) {
                throw new BusinessRuleException("BLOCK_NOT_IN_STADIUM", "Block " + blockId + " is not in this match's stadium");
            }
            MatchBlockPriceEntity row = existing.get(blockId);
            if (row != null) {
                row.changePrice(price);   // dirty checking writes the UPDATE at commit
            } else {
                prices.save(new MatchBlockPriceEntity(matchId, block, price));
            }
        });
        return getPrices(matchId);
    }
}
