package com.trader.strategy.strategies;

import com.trader.candle.model.Candle;
import com.trader.strategy.indicator.AtrIndicator;
import com.trader.strategy.regime.MarketRegime;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * Opening Range Breakout (ORB) Strategy.
 *
 * Setup logic:
 *   1. Define the Opening Range (OR) as the candles within the first N minutes
 *      of the London session (default 07:00–07:30 UTC).
 *   2. OR High = highest high; OR Low = lowest low within that window.
 *   3. After the window closes, watch for a breakout:
 *        - Close ABOVE OR High → BUY  (bullish momentum)
 *        - Close BELOW OR Low  → SELL (bearish momentum)
 *   4. SL is placed just beyond the opposite side of the OR.
 *   5. TP is sized at risk × rewardRatio.
 *
 * Stateless: the OR is computed fresh from the rolling candle buffer on every
 * call, derived from today's UTC date (taken from the latest candle timestamp).
 * This makes it correct in both live and backtest contexts.
 *
 * Daily single-signal assumption: the caller's cooldown guard prevents
 * re-entry after the first ORB signal fires. No state is kept here.
 *
 * Edge cases:
 *   - Before 07:30 UTC     → WAIT (window still forming)
 *   - No candles in window → WAIT (weekend, holiday, or late start)
 *   - OR range too small   → WAIT (low-volatility open, avoid whipsaw)
 */
@Slf4j
@Component
public class OrbStrategy implements Strategy {

    @Value("${strategy.orb.atr-period:14}")
    private int atrPeriod;

    @Value("${strategy.orb.sl-atr-multiplier:1.5}")
    private double slAtrMultiplier;

    @Value("${strategy.orb.reward-ratio:2.0}")
    private double rewardRatio;

    @Value("${strategy.orb.window-open-hour:7}")
    private int windowOpenHour;

    @Value("${strategy.orb.window-open-minute:0}")
    private int windowOpenMinute;

    @Value("${strategy.orb.window-close-hour:7}")
    private int windowCloseHour;

    @Value("${strategy.orb.window-close-minute:30}")
    private int windowCloseMinute;

    @Value("${strategy.orb.min-or-range-points:3.0}")
    private double minOrRangePoints;

    private static final int MIN_CANDLES = 30;

    @Override
    public String name() { return "ORB"; }

    /** Not used in regime-based flow — this strategy is selected by name only. */
    @Override
    public Set<MarketRegime> supportedRegimes() { return Set.of(); }

    @Override
    public Signal analyse(List<Candle> candles, List<Candle> ignored, MarketRegime ignoredRegime) {

        if (candles.size() < MIN_CANDLES) {
            return Signal.wait(String.format("Warming up (%d/%d candles)", candles.size(), MIN_CANDLES));
        }

        // ── Step 1: Resolve OR window for today (based on latest candle's UTC date) ──
        Candle    latest  = candles.get(candles.size() - 1);
        long      ts      = latest.getTimestamp();
        LocalDate today   = Instant.ofEpochSecond(ts).atZone(ZoneOffset.UTC).toLocalDate();

        long orOpen  = today.atTime(LocalTime.of(windowOpenHour,  windowOpenMinute))
                            .toEpochSecond(ZoneOffset.UTC);
        long orClose = today.atTime(LocalTime.of(windowCloseHour, windowCloseMinute))
                            .toEpochSecond(ZoneOffset.UTC);

        // ── Step 2: Guard — window not yet closed ─────────────────────────────
        if (ts < orClose) {
            return Signal.wait(String.format(
                    "OR window still forming — closes at %02d:%02d UTC",
                    windowCloseHour, windowCloseMinute));
        }

        // ── Step 3: Build OR from candles in the window ───────────────────────
        double orHigh = Double.NEGATIVE_INFINITY;
        double orLow  = Double.POSITIVE_INFINITY;
        int    count  = 0;

        for (Candle c : candles) {
            if (c.getTimestamp() >= orOpen && c.getTimestamp() < orClose) {
                orHigh = Math.max(orHigh, c.getHigh());
                orLow  = Math.min(orLow,  c.getLow());
                count++;
            }
        }

        if (count == 0) {
            return Signal.wait(String.format(
                    "No candles found in OR window %02d:%02d–%02d:%02d UTC (weekend/holiday or late start)",
                    windowOpenHour, windowOpenMinute, windowCloseHour, windowCloseMinute));
        }

        // ── Step 4: Range quality filter ─────────────────────────────────────
        double orRange = orHigh - orLow;
        if (orRange < minOrRangePoints) {
            return Signal.wait(String.format(
                    "OR range too tight (%.2f pts < %.2f min) — avoiding whipsaw",
                    orRange, minOrRangePoints));
        }

        // ── Step 5: ATR for SL calculation ───────────────────────────────────
        int      n      = candles.size();
        double[] atr    = AtrIndicator.calculate(candles, atrPeriod);
        double   curAtr = atr[n - 1];
        if (Double.isNaN(curAtr)) {
            return Signal.wait("ATR not ready (warmup)");
        }

        double price = latest.getClose();

        // ── Step 6: Breakout signals ──────────────────────────────────────────

        // Bullish ORB: close above OR High
        if (price > orHigh) {
            double entry      = price;
            double stopLoss   = orHigh - slAtrMultiplier * curAtr;
            double risk       = entry - stopLoss;
            double takeProfit = entry + risk * rewardRatio;

            return Signal.builder()
                    .type(SignalType.BUY)
                    .strategyName(name())
                    .entry(entry)
                    .stopLoss(stopLoss)
                    .takeProfit(takeProfit)
                    .rrRatio(rewardRatio)
                    .reason(String.format(
                            "ORB breakout above %.2f | OR[%.2f–%.2f] range=%.2f pts | ATR=%.2f",
                            orHigh, orLow, orHigh, orRange, curAtr))
                    .timestamp(ts)
                    .build();
        }

        // Bearish ORB: close below OR Low
        if (price < orLow) {
            double entry      = price;
            double stopLoss   = orLow + slAtrMultiplier * curAtr;
            double risk       = stopLoss - entry;
            double takeProfit = entry - risk * rewardRatio;

            return Signal.builder()
                    .type(SignalType.SELL)
                    .strategyName(name())
                    .entry(entry)
                    .stopLoss(stopLoss)
                    .takeProfit(takeProfit)
                    .rrRatio(rewardRatio)
                    .reason(String.format(
                            "ORB breakdown below %.2f | OR[%.2f–%.2f] range=%.2f pts | ATR=%.2f",
                            orLow, orLow, orHigh, orRange, curAtr))
                    .timestamp(ts)
                    .build();
        }

        return Signal.wait(String.format(
                "Price %.2f inside OR [%.2f–%.2f] — waiting for breakout",
                price, orLow, orHigh));
    }
}
