package com.trader.strategy.strategies;

import com.trader.candle.model.Candle;
import com.trader.strategy.indicator.MaCalculator;
import com.trader.strategy.indicator.MaType;
import com.trader.strategy.regime.MarketRegime;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 200 EMA Breakout Strategy.
 *
 * Pattern (2-candle confirmation):
 *
 *   Breakout candle (n-2): closes above EMA(200) for BUY, or below for SELL.
 *
 *   Entry candle (n-1):
 *     BUY  — closes above breakout candle's HIGH
 *            AND its low does not touch EMA(200)  (cleanly above)
 *     SELL — closes below breakout candle's LOW
 *            AND its high does not touch EMA(200) (cleanly below)
 *
 * No fixed TP — pure entry signal.
 * SL: breakout candle's low (BUY) / high (SELL).
 */
@Slf4j
@Component
public class Ema200BreakoutStrategy implements Strategy {

    @Value("${strategy.ema200-breakout.ema-period:200}")
    private int emaPeriod;

    private static final int MIN_CANDLES = 205;

    @Override
    public String name() { return "EMA200_BREAKOUT"; }

    @Override
    public Set<MarketRegime> supportedRegimes() {
        return EnumSet.of(
                MarketRegime.TRENDING_UP,
                MarketRegime.TRENDING_DOWN,
                MarketRegime.RANGING,
                MarketRegime.BREAKOUT
        );
    }

    @Override
    public Signal analyse(List<Candle> candles, List<Candle> ignored, MarketRegime ignoredRegime) {

        if (candles.size() < MIN_CANDLES) {
            return Signal.wait(String.format("Warming up (%d/%d candles)", candles.size(), MIN_CANDLES));
        }

        int    n         = candles.size();
        Candle breakout  = candles.get(n - 2);   // the candle that crossed EMA200
        Candle entry     = candles.get(n - 1);   // the confirmation candle
        long   ts        = entry.getTimestamp();

        double[] closes  = candles.stream().mapToDouble(Candle::getClose).toArray();
        double[] ema200  = MaCalculator.calculate(closes, emaPeriod, MaType.EMA);

        double emaAtBreakout = ema200[n - 2];
        double emaAtEntry    = ema200[n - 1];

        if (Double.isNaN(emaAtBreakout) || Double.isNaN(emaAtEntry)) {
            return Signal.wait("EMA200 not ready (warmup)");
        }

        // ── BUY setup ─────────────────────────────────────────────────────────
        // 1. Breakout candle closed above EMA200
        // 2. Entry candle closes above breakout candle's high
        // 3. Entry candle's low does not touch EMA200 (cleanly above)
        if (breakout.getClose() > emaAtBreakout
                && entry.getClose() > breakout.getHigh()
                && entry.getLow()   > emaAtEntry) {

            log.debug("EMA200 BUY setup | EMA={} breakout.high={} entry.close={} entry.low={}",
                    emaAtEntry, breakout.getHigh(), entry.getClose(), entry.getLow());

            return Signal.builder()
                    .type(SignalType.BUY)
                    .strategyName(name())
                    .entry(entry.getClose())
                    .stopLoss(breakout.getLow())
                    .takeProfit(0)
                    .rrRatio(0)
                    .reason(String.format(
                            "EMA200 breakout LONG | EMA=%.2f | Breakout high=%.2f | Entry close=%.2f | SL=%.2f",
                            emaAtEntry, breakout.getHigh(), entry.getClose(), breakout.getLow()))
                    .timestamp(ts)
                    .build();
        }

        // ── SELL setup ────────────────────────────────────────────────────────
        // 1. Breakout candle closed below EMA200
        // 2. Entry candle closes below breakout candle's low
        // 3. Entry candle's high does not touch EMA200 (cleanly below)
        if (breakout.getClose() < emaAtBreakout
                && entry.getClose() < breakout.getLow()
                && entry.getHigh()  < emaAtEntry) {

            log.debug("EMA200 SELL setup | EMA={} breakout.low={} entry.close={} entry.high={}",
                    emaAtEntry, breakout.getLow(), entry.getClose(), entry.getHigh());

            return Signal.builder()
                    .type(SignalType.SELL)
                    .strategyName(name())
                    .entry(entry.getClose())
                    .stopLoss(breakout.getHigh())
                    .takeProfit(0)
                    .rrRatio(0)
                    .reason(String.format(
                            "EMA200 breakout SHORT | EMA=%.2f | Breakout low=%.2f | Entry close=%.2f | SL=%.2f",
                            emaAtEntry, breakout.getLow(), entry.getClose(), breakout.getHigh()))
                    .timestamp(ts)
                    .build();
        }

        return Signal.wait(String.format(
                "No EMA200 breakout setup | EMA=%.2f | Close=%.2f",
                emaAtEntry, entry.getClose()));
    }
}
