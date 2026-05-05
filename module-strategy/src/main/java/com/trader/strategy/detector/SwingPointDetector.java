package com.trader.strategy.detector;

import com.trader.candle.model.Candle;
import com.trader.strategy.model.SwingPoint;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Detects swing highs and swing lows from a candle list.
 *
 * A swing high = candle whose HIGH is higher than N candles on both sides.
 * A swing low  = candle whose LOW  is lower  than N candles on both sides.
 *
 * These represent liquidity pools where stop losses cluster.
 */
@Slf4j
@Component
public class SwingPointDetector {

    private static final int DEFAULT_STRENGTH = 3; // candles on each side

    /**
     * Detects all swing highs and lows in the candle list.
     *
     * @param candles  candle list (15m or 1h)
     * @param strength number of candles on each side to confirm a swing
     */
    public List<SwingPoint> detect(List<Candle> candles, int strength) {
        List<SwingPoint> swings = new ArrayList<>();

        for (int i = strength; i < candles.size() - strength; i++) {
            Candle candle = candles.get(i);

            if (isSwingHigh(candles, i, strength)) {
                swings.add(SwingPoint.builder()
                        .type(SwingPoint.Type.HIGH)
                        .price(candle.getHigh())
                        .timestamp(candle.getTimestamp())
                        .index(i)
                        .swept(false)
                        .build());
            }

            if (isSwingLow(candles, i, strength)) {
                swings.add(SwingPoint.builder()
                        .type(SwingPoint.Type.LOW)
                        .price(candle.getLow())
                        .timestamp(candle.getTimestamp())
                        .index(i)
                        .swept(false)
                        .build());
            }
        }

        log.debug("Detected {} swing points in {} candles", swings.size(), candles.size());
        return swings;
    }

    public List<SwingPoint> detect(List<Candle> candles) {
        return detect(candles, DEFAULT_STRENGTH);
    }

    /**
     * Checks the most recent candle to see if it swept any swing points.
     * A sweep = price violated the swing level but closed back on the other side.
     */
    public void markSwept(List<SwingPoint> swings, Candle latestCandle) {
        for (SwingPoint swing : swings) {
            if (swing.isSwept()) continue;

            if (swing.isHigh()) {
                // Swept high = candle wick went above it but closed below
                boolean wickAbove  = latestCandle.getHigh()  > swing.getPrice();
                boolean closedBelow = latestCandle.getClose() < swing.getPrice();
                if (wickAbove && closedBelow) {
                    swing.setSwept(true);
                    log.debug("Swing HIGH swept at {:.2f}", swing.getPrice());
                }
            } else {
                // Swept low = candle wick went below it but closed above
                boolean wickBelow  = latestCandle.getLow()   < swing.getPrice();
                boolean closedAbove = latestCandle.getClose() > swing.getPrice();
                if (wickBelow && closedAbove) {
                    swing.setSwept(true);
                    log.debug("Swing LOW swept at {:.2f}", swing.getPrice());
                }
            }
        }
    }

    // ── Private helpers ───────────────────────────────────────────────────

    private boolean isSwingHigh(List<Candle> candles, int i, int strength) {
        double high = candles.get(i).getHigh();
        for (int j = i - strength; j < i + strength + 1; j++) {
            if (j == i) continue;
            if (candles.get(j).getHigh() >= high) return false;
        }
        return true;
    }

    private boolean isSwingLow(List<Candle> candles, int i, int strength) {
        double low = candles.get(i).getLow();
        for (int j = i - strength; j < i + strength + 1; j++) {
            if (j == i) continue;
            if (candles.get(j).getLow() <= low) return false;
        }
        return true;
    }
}
