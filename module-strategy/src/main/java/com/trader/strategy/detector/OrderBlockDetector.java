package com.trader.strategy.detector;

import com.trader.candle.model.Candle;
import com.trader.strategy.model.OrderBlock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Detects Order Blocks from a candle list.
 *
 * Bullish OB: last BEARISH candle before a strong impulsive move UP
 * Bearish OB: last BULLISH candle before a strong impulsive move DOWN
 *
 * Validity rules:
 *   - The impulse move after the OB must be >= impulseMultiplier × avgRange
 *   - The OB must not have been mitigated (price returned into its zone)
 */
@Slf4j
@Component
public class OrderBlockDetector {

    private static final double DEFAULT_IMPULSE_MULTIPLIER = 1.5;
    private static final int    DEFAULT_IMPULSE_CANDLES    = 3;

    /**
     * Detects all valid unmitigated order blocks.
     */
    public List<OrderBlock> detect(List<Candle> candles,
                                   double impulseMultiplier,
                                   int impulseCandles) {
        List<OrderBlock> blocks = new ArrayList<>();

        if (candles.size() < impulseCandles + 2) return blocks;

        double avgRange = candles.stream()
                .mapToDouble(Candle::range)
                .average()
                .orElse(1.0);

        double impulseThreshold = avgRange * impulseMultiplier;

        for (int i = 1; i < candles.size() - impulseCandles; i++) {
            Candle obCandle = candles.get(i);

            // Check impulse move after this candle
            double impulseSize = measureImpulse(candles, i, impulseCandles);

            if (impulseSize < impulseThreshold) continue;

            boolean isBullishImpulse = candles.get(i + 1).getClose() > obCandle.getClose();
            boolean isBearishImpulse = candles.get(i + 1).getClose() < obCandle.getClose();

            // Bullish OB = last bearish candle before bullish impulse
            if (isBullishImpulse && obCandle.isBullish() == false) {
                OrderBlock ob = OrderBlock.builder()
                        .type(OrderBlock.Type.BULLISH)
                        .high(obCandle.getHigh())
                        .low(obCandle.getLow())
                        .mid((obCandle.getHigh() + obCandle.getLow()) / 2)
                        .timestamp(obCandle.getTimestamp())
                        .index(i)
                        .impulseSize(impulseSize)
                        .mitigated(false)
                        .build();
                blocks.add(ob);
            }

            // Bearish OB = last bullish candle before bearish impulse
            if (isBearishImpulse && obCandle.isBullish()) {
                OrderBlock ob = OrderBlock.builder()
                        .type(OrderBlock.Type.BEARISH)
                        .high(obCandle.getHigh())
                        .low(obCandle.getLow())
                        .mid((obCandle.getHigh() + obCandle.getLow()) / 2)
                        .timestamp(obCandle.getTimestamp())
                        .index(i)
                        .impulseSize(impulseSize)
                        .mitigated(false)
                        .build();
                blocks.add(ob);
            }
        }

        // Mark mitigated OBs (price returned into zone)
        markMitigated(blocks, candles);

        log.debug("Detected {} order blocks ({} unmitigated)",
                blocks.size(), blocks.stream().filter(ob -> !ob.isMitigated()).count());
        return blocks;
    }

    public List<OrderBlock> detect(List<Candle> candles) {
        return detect(candles, DEFAULT_IMPULSE_MULTIPLIER, DEFAULT_IMPULSE_CANDLES);
    }

    /**
     * Returns the most recent unmitigated OB of the given type,
     * or null if none found.
     */
    public OrderBlock findNearest(List<OrderBlock> blocks, OrderBlock.Type type, double currentPrice) {
        return blocks.stream()
                .filter(ob -> ob.getType() == type)
                .filter(ob -> !ob.isMitigated())
                .filter(ob -> type == OrderBlock.Type.BULLISH
                        ? ob.getHigh() < currentPrice   // bullish OB should be below price
                        : ob.getLow()  > currentPrice)  // bearish OB should be above price
                .reduce((first, second) -> second)      // take the most recent
                .orElse(null);
    }

    // ── Private helpers ───────────────────────────────────────────────────

    /** Measures the total price movement over the next N candles after index i */
    private double measureImpulse(List<Candle> candles, int i, int impulseCandles) {
        double startClose = candles.get(i).getClose();
        double maxMove    = 0;

        for (int j = i + 1; j <= i + impulseCandles && j < candles.size(); j++) {
            double move = Math.abs(candles.get(j).getClose() - startClose);
            maxMove = Math.max(maxMove, move);
        }
        return maxMove;
    }

    /** Marks OBs as mitigated if subsequent candles traded into their zone */
    private void markMitigated(List<OrderBlock> blocks, List<Candle> candles) {
        for (OrderBlock ob : blocks) {
            for (int i = ob.getIndex() + 1; i < candles.size(); i++) {
                Candle c = candles.get(i);
                if (ob.contains(c.getClose())) {
                    ob.setMitigated(true);
                    break;
                }
            }
        }
    }
}
