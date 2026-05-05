package com.trader.strategy.strategies;

import com.trader.candle.model.Candle;
import com.trader.strategy.filter.PdhlFilter;
import com.trader.strategy.filter.PdhlResult;
import com.trader.strategy.filter.SessionFilter;
import com.trader.strategy.indicator.AtrIndicator;
import com.trader.strategy.regime.MarketRegime;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Previous Day High / Low Breakout Strategy.
 *
 * Setup logic:
 *   1. Compute yesterday's high (PDH) and low (PDL) from the candle buffer.
 *   2. BUY  when the current candle closes ABOVE PDH — breakout of resistance.
 *   3. SELL when the current candle closes BELOW PDL — breakdown of support.
 *
 * SL is placed on the other side of the violated level using an ATR buffer.
 * TP is sized at risk × rewardRatio.
 *
 * Only fires during London or NY session (configurable).
 *
 * Note: Requires at least 2 UTC calendar days of candles in the buffer to
 * compute PDH/PDL. At the 3m timeframe with a 300-candle buffer (~15 hours),
 * this is reliably available once the session is underway and the buffer
 * contains candles from before the prior day's UTC midnight.
 */
@Slf4j
@Component
public class PdhlStrategy implements Strategy {

    @Value("${strategy.pdhl-breakout.atr-period:14}")
    private int atrPeriod;

    @Value("${strategy.pdhl-breakout.sl-atr-multiplier:1.5}")
    private double slAtrMultiplier;

    @Value("${strategy.pdhl-breakout.reward-ratio:2.0}")
    private double rewardRatio;

    @Value("${strategy.pdhl-breakout.proximity-points:10.0}")
    private double proximityPoints;

    @Value("${strategy.pdhl-breakout.session-filter-enabled:true}")
    private boolean sessionFilterEnabled;

    private static final int MIN_CANDLES = 50;

    @Override
    public String name() { return "PDHL_BREAKOUT"; }

    /** Not used in regime-based flow — this strategy is selected by name only. */
    @Override
    public Set<MarketRegime> supportedRegimes() { return Set.of(); }

    @Override
    public Signal analyse(List<Candle> candles, List<Candle> ignored, MarketRegime ignoredRegime) {

        if (candles.size() < MIN_CANDLES) {
            return Signal.wait(String.format("Warming up (%d/%d candles)", candles.size(), MIN_CANDLES));
        }

        // ── Step 1: Previous day levels ──────────────────────────────────────
        PdhlResult pdhl = PdhlFilter.analyse(candles, proximityPoints);
        if (pdhl.getPdh() == 0 && pdhl.getPdl() == 0) {
            return Signal.wait("PDH/PDL unavailable — buffer does not yet span 2 UTC days");
        }

        int    n      = candles.size();
        Candle latest = candles.get(n - 1);
        long   ts     = latest.getTimestamp();
        double price  = latest.getClose();
        double pdh    = pdhl.getPdh();
        double pdl    = pdhl.getPdl();

        // ── Step 2: Session filter ────────────────────────────────────────────
        if (sessionFilterEnabled && !SessionFilter.isInSession(ts)) {
            return Signal.wait("Outside London/NY session — " + SessionFilter.sessionName(ts));
        }
        String session = SessionFilter.sessionName(ts);

        // ── Step 3: ATR for SL calculation ───────────────────────────────────
        double[] atr    = AtrIndicator.calculate(candles, atrPeriod);
        double   curAtr = atr[n - 1];
        if (Double.isNaN(curAtr)) {
            return Signal.wait("ATR not ready (warmup)");
        }

        // ── Step 4: Breakout signals ──────────────────────────────────────────

        // Bullish: close above PDH
        if (price > pdh) {
            double entry     = price;
            double stopLoss  = pdh - slAtrMultiplier * curAtr;
            double risk      = entry - stopLoss;
            double takeProfit = entry + risk * rewardRatio;

            return Signal.builder()
                    .type(SignalType.BUY)
                    .strategyName(name())
                    .entry(entry)
                    .stopLoss(stopLoss)
                    .takeProfit(takeProfit)
                    .rrRatio(rewardRatio)
                    .reason(String.format(
                            "Breakout above PDH %.2f | Close=%.2f | ATR=%.2f | Session=%s",
                            pdh, price, curAtr, session))
                    .timestamp(ts)
                    .build();
        }

        // Bearish: close below PDL
        if (price < pdl) {
            double entry      = price;
            double stopLoss   = pdl + slAtrMultiplier * curAtr;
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
                            "Breakdown below PDL %.2f | Close=%.2f | ATR=%.2f | Session=%s",
                            pdl, price, curAtr, session))
                    .timestamp(ts)
                    .build();
        }

        return Signal.wait(String.format(
                "Price %.2f between PDH %.2f and PDL %.2f — no breakout",
                price, pdh, pdl));
    }
}
