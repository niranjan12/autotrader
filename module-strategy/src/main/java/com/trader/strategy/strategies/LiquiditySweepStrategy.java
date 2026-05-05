package com.trader.strategy.strategies;

import com.trader.candle.model.Candle;
import com.trader.strategy.detector.OrderBlockDetector;
import com.trader.strategy.detector.SwingPointDetector;
import com.trader.strategy.model.OrderBlock;
import com.trader.strategy.model.SwingPoint;
import com.trader.strategy.regime.MarketRegime;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Liquidity Sweep + Order Block Strategy.
 *
 * Setup logic:
 *   1. Find recent swing highs/lows (liquidity pools)
 *   2. Detect if the latest candle swept a swing point
 *      (wick violated the level but closed back on the other side)
 *   3. Find the nearest unmitigated Order Block in the reversal direction
 *   4. If price is at or near the OB → generate entry signal
 *
 * Bullish setup (BUY):
 *   - Price sweeps a swing LOW (hunts sell-side liquidity)
 *   - Closes back above the swept level
 *   - Nearest bullish OB below price → BUY at OB zone
 *   - SL below OB low, TP at next swing high
 *
 * Bearish setup (SELL):
 *   - Price sweeps a swing HIGH (hunts buy-side liquidity)
 *   - Closes back below the swept level
 *   - Nearest bearish OB above price → SELL at OB zone
 *   - SL above OB high, TP at next swing low
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LiquiditySweepStrategy implements Strategy {

    private final SwingPointDetector  swingDetector;
    private final OrderBlockDetector  obDetector;

    @Value("${strategy.liquidity-sweep.swing-strength:3}")
    private int swingStrength;

    @Value("${strategy.liquidity-sweep.ob-proximity-pct:0.3}")
    private double obProximityPct;

    @Value("${strategy.risk.reward-ratio:2.0}")
    private double rewardRatio;

    @Override
    public String name() { return "LiquiditySweep+OB"; }

    @Override
    public Set<MarketRegime> supportedRegimes() {
        return Set.of(
                MarketRegime.RANGING,
                MarketRegime.TRENDING_UP,
                MarketRegime.TRENDING_DOWN
        );
    }

    @Override
    public Signal analyse(List<Candle> candles15m, List<Candle> candles1h, MarketRegime regime) {
        if (candles15m.size() < 20) {
            return Signal.wait("Not enough 15m candles (need 20+)");
        }

        Candle latest = candles15m.get(candles15m.size() - 1);
        double currentPrice = latest.getClose();

        // Step 1 — Detect swing points
        List<SwingPoint> swings = swingDetector.detect(candles15m, swingStrength);
        if (swings.isEmpty()) {
            return Signal.wait("No swing points detected");
        }

        // Step 2 — Check if latest candle swept any swing
        swingDetector.markSwept(swings, latest);

        boolean bullishSweep = swings.stream()
                .anyMatch(s -> s.isLow() && s.isSwept());
        boolean bearishSweep = swings.stream()
                .anyMatch(s -> s.isHigh() && s.isSwept());

        if (!bullishSweep && !bearishSweep) {
            return Signal.wait("No liquidity sweep detected on latest candle");
        }

        // Step 3 — Detect order blocks
        List<OrderBlock> orderBlocks = obDetector.detect(candles15m);

        // Step 4 — Bullish setup
        if (bullishSweep && !isBearishRegime(regime)) {
            OrderBlock ob = obDetector.findNearest(orderBlocks, OrderBlock.Type.BULLISH, currentPrice);
            if (ob == null) {
                return Signal.wait("Bullish sweep found but no unmitigated bullish OB nearby");
            }
            if (!ob.isNear(currentPrice, obProximityPct)) {
                return Signal.wait(String.format(
                        "Bullish OB found at %.2f-%.2f but price %.2f not in zone yet",
                        ob.getLow(), ob.getHigh(), currentPrice));
            }

            double entry    = ob.getMid();
            double stopLoss = ob.getLow() - (ob.getHigh() - ob.getLow()) * 0.1;
            double risk     = entry - stopLoss;
            double takeProfit = entry + (risk * rewardRatio);

            return Signal.builder()
                    .type(SignalType.BUY)
                    .regime(regime)
                    .strategyName(name())
                    .entry(entry)
                    .stopLoss(stopLoss)
                    .takeProfit(takeProfit)
                    .rrRatio(rewardRatio)
                    .reason(String.format(
                            "Bullish sweep of swing low → price at bullish OB [%.2f-%.2f]",
                            ob.getLow(), ob.getHigh()))
                    .timestamp(latest.getTimestamp())
                    .build();
        }

        // Step 5 — Bearish setup
        if (bearishSweep && !isBullishRegime(regime)) {
            OrderBlock ob = obDetector.findNearest(orderBlocks, OrderBlock.Type.BEARISH, currentPrice);
            if (ob == null) {
                return Signal.wait("Bearish sweep found but no unmitigated bearish OB nearby");
            }
            if (!ob.isNear(currentPrice, obProximityPct)) {
                return Signal.wait(String.format(
                        "Bearish OB found at %.2f-%.2f but price %.2f not in zone yet",
                        ob.getLow(), ob.getHigh(), currentPrice));
            }

            double entry    = ob.getMid();
            double stopLoss = ob.getHigh() + (ob.getHigh() - ob.getLow()) * 0.1;
            double risk     = stopLoss - entry;
            double takeProfit = entry - (risk * rewardRatio);

            return Signal.builder()
                    .type(SignalType.SELL)
                    .regime(regime)
                    .strategyName(name())
                    .entry(entry)
                    .stopLoss(stopLoss)
                    .takeProfit(takeProfit)
                    .rrRatio(rewardRatio)
                    .reason(String.format(
                            "Bearish sweep of swing high → price at bearish OB [%.2f-%.2f]",
                            ob.getLow(), ob.getHigh()))
                    .timestamp(latest.getTimestamp())
                    .build();
        }

        return Signal.wait("Sweep detected but regime conflict — skipping");
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private boolean isBullishRegime(MarketRegime regime) {
        return regime == MarketRegime.TRENDING_UP;
    }

    private boolean isBearishRegime(MarketRegime regime) {
        return regime == MarketRegime.TRENDING_DOWN;
    }
}
