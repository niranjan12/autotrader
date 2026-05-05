package com.trader.strategy.regime;

import com.trader.candle.model.Candle;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Analyses 1h candles and detects the current market regime (mood).
 *
 * Detection logic:
 *   1. Swing structure  → Trending up / down (HH+HL or LH+LL)
 *   2. Range tightness  → Breakout (price compressed)
 *   3. Volatility spike → Avoid (news / erratic moves)
 *   4. Session check    → London (07:00-12:00 UTC) / NY (12:00-17:00 UTC)
 */
@Slf4j
@Component
public class RegimeDetector {

    @Value("${strategy.regime.swing-lookback:10}")
    private int swingLookback;

    @Value("${strategy.regime.volatility-avoid-threshold:2.5}")
    private double volatilityAvoidThreshold;

    @Value("${strategy.regime.breakout-compression-ratio:0.5}")
    private double breakoutCompressionRatio;

    @Value("${strategy.regime.trend-swing-count:3}")
    private int trendSwingCount;

    /**
     * Detects the current market regime from 1h candles.
     *
     * @param candles1h  recent 1h candles (at least 20 recommended)
     * @return RegimeResult with detected regime and reasoning
     */
    public RegimeResult detect(List<Candle> candles1h) {
        if (candles1h == null || candles1h.size() < 10) {
            return RegimeResult.builder()
                    .regime(MarketRegime.AVOID)
                    .reason("Not enough candles to analyse (need 10+)")
                    .swingCount(0)
                    .avgRange(0)
                    .volatilityRatio(0)
                    .inSession(false)
                    .build();
        }

        List<Candle> recent = candles1h.subList(
                Math.max(0, candles1h.size() - swingLookback), candles1h.size());

        double avgRange        = calcAvgRange(recent);
        double latestRange     = recent.get(recent.size() - 1).range();
        double volatilityRatio = avgRange > 0 ? latestRange / avgRange : 1.0;
        boolean inSession      = isInTradingSession(recent.get(recent.size() - 1));

        // 1. Volatility spike → AVOID
        if (volatilityRatio >= volatilityAvoidThreshold) {
            return buildResult(MarketRegime.AVOID,
                    String.format("Volatility spike: %.1fx normal range (news/event likely)",
                            volatilityRatio),
                    0, avgRange, volatilityRatio, inSession);
        }

        // 2. Detect swing structure
        int swingScore = calcSwingScore(recent);

        // 3. Trending up
        if (swingScore >= trendSwingCount) {
            return buildResult(MarketRegime.TRENDING_UP,
                    String.format("Bullish structure: %d consecutive HH+HL detected", swingScore),
                    swingScore, avgRange, volatilityRatio, inSession);
        }

        // 4. Trending down
        if (swingScore <= -trendSwingCount) {
            return buildResult(MarketRegime.TRENDING_DOWN,
                    String.format("Bearish structure: %d consecutive LH+LL detected", Math.abs(swingScore)),
                    swingScore, avgRange, volatilityRatio, inSession);
        }

        // 5. Breakout — tight compression (candles smaller than usual)
        double compressionRatio = avgRange > 0 ? latestRange / avgRange : 1.0;
        if (compressionRatio <= breakoutCompressionRatio) {
            return buildResult(MarketRegime.BREAKOUT,
                    String.format("Tight compression: range is %.1f%% of average — breakout likely",
                            compressionRatio * 100),
                    swingScore, avgRange, volatilityRatio, inSession);
        }

        // 6. Default → RANGING
        return buildResult(MarketRegime.RANGING,
                "No clear trend structure — price ranging between levels",
                swingScore, avgRange, volatilityRatio, inSession);
    }

    // ── Swing structure ───────────────────────────────────────────────────

    /**
     * Returns a swing score:
     *  +N = N consecutive higher highs + higher lows (bullish)
     *  -N = N consecutive lower highs + lower lows (bearish)
     *   0 = mixed / no trend
     */
    private int calcSwingScore(List<Candle> candles) {
        int bullCount = 0;
        int bearCount = 0;

        for (int i = 1; i < candles.size(); i++) {
            Candle prev = candles.get(i - 1);
            Candle curr = candles.get(i);

            boolean higherHigh = curr.getHigh() > prev.getHigh();
            boolean higherLow  = curr.getLow()  > prev.getLow();
            boolean lowerHigh  = curr.getHigh() < prev.getHigh();
            boolean lowerLow   = curr.getLow()  < prev.getLow();

            if (higherHigh && higherLow) {
                bullCount++;
                bearCount = 0;
            } else if (lowerHigh && lowerLow) {
                bearCount++;
                bullCount = 0;
            } else {
                // Mixed candle — reset streaks
                bullCount = 0;
                bearCount = 0;
            }
        }

        return bullCount > 0 ? bullCount : -bearCount;
    }

    // ── Volatility ────────────────────────────────────────────────────────

    private double calcAvgRange(List<Candle> candles) {
        return candles.stream()
                .mapToDouble(Candle::range)
                .average()
                .orElse(0);
    }

    // ── Session detection ─────────────────────────────────────────────────

    /**
     * Returns true if the candle falls within London (07:00-12:00 UTC)
     * or New York (12:00-17:00 UTC) sessions.
     */
    private boolean isInTradingSession(Candle candle) {
        ZonedDateTime dt = Instant.ofEpochSecond(candle.getTimestamp())
                .atZone(ZoneOffset.UTC);
        int hour = dt.getHour();
        return (hour >= 7 && hour < 12) || (hour >= 12 && hour < 17);
    }

    // ── Builder helper ────────────────────────────────────────────────────

    private RegimeResult buildResult(MarketRegime regime, String reason,
                                     int swingCount, double avgRange,
                                     double volatilityRatio, boolean inSession) {
        log.info("Market regime: {} — {}", regime, reason);
        return RegimeResult.builder()
                .regime(regime)
                .reason(reason)
                .swingCount(swingCount)
                .avgRange(avgRange)
                .volatilityRatio(volatilityRatio)
                .inSession(inSession)
                .build();
    }
}
