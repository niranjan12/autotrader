package com.trader.strategy.strategies;

import com.trader.candle.model.Candle;
import com.trader.strategy.filter.NewsFilter;
import com.trader.strategy.filter.SessionFilter;
import com.trader.strategy.indicator.AdxIndicator;
import com.trader.strategy.indicator.AtrIndicator;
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
 * Triple EMA + ATR Strategy — runs on 3m candles.
 *
 * Trend  : EMA(200) — macro bias
 *           price > EMA200 → BULL zone (longs only)
 *           price < EMA200 → BEAR zone (shorts only)
 *
 * Signal : EMA(9) crosses EMA(21) in the direction of the trend
 *           EMA9 crosses above EMA21 in BULL zone → LONG
 *           EMA9 crosses below EMA21 in BEAR zone → SHORT
 *
 * Filter : Signal candle body must be ≥ (atrBodyFactor × ATR14)
 *           Eliminates doji / indecision bars at the crossover
 *
 * SL     : ATR(14) × slAtrMultiplier below/above entry
 * TP     : entry ± risk × rewardRatio  (default 1:2)
 */
@Slf4j
@Component
public class StemaMaStrategy implements Strategy {

    // ── EMA periods ───────────────────────────────────────────────────────────

    @Value("${strategy.triple-ema.fast-period:9}")
    private int fastPeriod;

    @Value("${strategy.triple-ema.slow-period:21}")
    private int slowPeriod;

    @Value("${strategy.triple-ema.trend-period:200}")
    private int trendPeriod;

    // ── ATR-based SL ─────────────────────────────────────────────────────────

    @Value("${strategy.triple-ema.atr-period:14}")
    private int atrPeriod;

    @Value("${strategy.triple-ema.sl-atr-multiplier:1.5}")
    private double slAtrMultiplier;

    // ── Signal quality filter ─────────────────────────────────────────────────

    @Value("${strategy.triple-ema.min-body-atr-ratio:0.3}")
    private double minBodyAtrRatio;   // signal candle body must be >= ratio × ATR

    // ── ADX trend-strength filter ─────────────────────────────────────────────

    @Value("${strategy.triple-ema.adx-period:14}")
    private int adxPeriod;

    @Value("${strategy.triple-ema.adx-min-threshold:20.0}")
    private double adxMinThreshold;   // skip trade if ADX below this (choppy market)

    // ── SL cap ───────────────────────────────────────────────────────────────

    @Value("${strategy.triple-ema.max-sl-pts:8.0}")
    private double maxSlPts;          // never allow SL wider than this many points

    // ── Trade management ─────────────────────────────────────────────────────

    @Value("${strategy.triple-ema.reward-ratio:2.0}")
    private double rewardRatio;

    @Value("${strategy.triple-ema.session-filter-enabled:false}")
    private boolean sessionFilterEnabled;

    // ── Warmup: need at least trendPeriod + buffer ────────────────────────────

    private static final int MIN_CANDLES = 210;

    // ─────────────────────────────────────────────────────────────────────────

    @Override
    public String name() { return "TRIPLE_EMA_ATR"; }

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
    public Signal analyse(List<Candle> candles3m, List<Candle> ignored, MarketRegime ignored2) {

        // ── Warmup guard ─────────────────────────────────────────────────────
        if (candles3m.size() < MIN_CANDLES) {
            return Signal.wait(String.format("Warming up (%d/%d candles)", candles3m.size(), MIN_CANDLES));
        }

        int    n      = candles3m.size();
        Candle latest = candles3m.get(n - 1);
        double price  = latest.getClose();
        long   ts     = latest.getTimestamp();

        // ── Step 1: Calculate indicators ─────────────────────────────────────
        double[] closes = candles3m.stream().mapToDouble(Candle::getClose).toArray();

        double[] ema9   = MaCalculator.calculate(closes, fastPeriod,  MaType.EMA);
        double[] ema21  = MaCalculator.calculate(closes, slowPeriod,  MaType.EMA);
        double[] ema200 = MaCalculator.calculate(closes, trendPeriod, MaType.EMA);
        double[] atr    = AtrIndicator.calculate(candles3m, atrPeriod);

        double curEma9   = ema9[n - 1],   prevEma9   = ema9[n - 2];
        double curEma21  = ema21[n - 1],  prevEma21  = ema21[n - 2];
        double curEma200 = ema200[n - 1];
        double curAtr    = atr[n - 1];

        if (Double.isNaN(curEma200) || Double.isNaN(curAtr)) {
            return Signal.wait("Indicators not yet ready (warmup)");
        }

        // ── Step 2: EMA(200) trend zone ───────────────────────────────────────
        boolean isBullZone = price > curEma200;
        boolean isBearZone = price < curEma200;

        if (!isBullZone && !isBearZone) {
            return Signal.wait(String.format("Price (%.2f) exactly on EMA200 (%.2f)", price, curEma200));
        }

        // ── Step 3: EMA9 / EMA21 crossover ───────────────────────────────────
        boolean crossedAbove = prevEma9 < prevEma21 && curEma9 > curEma21;  // bullish cross
        boolean crossedBelow = prevEma9 > prevEma21 && curEma9 < curEma21;  // bearish cross

        if (!crossedAbove && !crossedBelow) {
            return Signal.wait(String.format(
                    "No EMA cross (EMA9=%.2f EMA21=%.2f zone=%s)",
                    curEma9, curEma21, isBullZone ? "BULL" : "BEAR"));
        }

        // Cross must align with macro trend
        if (crossedAbove && isBearZone) {
            return Signal.wait(String.format(
                    "EMA9 crossed above EMA21 but price (%.2f) below EMA200 (%.2f) — counter-trend",
                    price, curEma200));
        }
        if (crossedBelow && isBullZone) {
            return Signal.wait(String.format(
                    "EMA9 crossed below EMA21 but price (%.2f) above EMA200 (%.2f) — counter-trend",
                    price, curEma200));
        }

        // ── Step 4: ADX trend-strength filter ────────────────────────────────
        double adx = AdxIndicator.latest(candles3m, adxPeriod);
        if (!Double.isNaN(adx) && adx < adxMinThreshold) {
            return Signal.wait(String.format(
                    "ADX=%.1f < %.1f — ranging/choppy market, skipping signal",
                    adx, adxMinThreshold));
        }

        // ── Step 5: Candle body quality filter ───────────────────────────────
        double body    = latest.bodySize();
        double minBody = minBodyAtrRatio * curAtr;
        if (body < minBody) {
            return Signal.wait(String.format(
                    "Weak signal candle (body=%.2f < %.2f = %.1f×ATR) — possible doji",
                    body, minBody, minBodyAtrRatio));
        }

        // ── Step 5: Session filter (optional) ────────────────────────────────
        if (sessionFilterEnabled && !SessionFilter.isInSession(ts)) {
            return Signal.wait("Outside London/NY session — " + SessionFilter.sessionName(ts));
        }
        String sessionName = SessionFilter.sessionName(ts);

        // ── Step 6: News filter ───────────────────────────────────────────────
        if (NewsFilter.isRedNewsImminent(ts)) {
            return Signal.wait("Red-impact news imminent — skipping signal");
        }

        // ── Build signal ──────────────────────────────────────────────────────
        if (crossedAbove) {
            double entry     = price;
            double rawSl     = entry - slAtrMultiplier * curAtr;
            double stopLoss  = Math.max(rawSl, entry - maxSlPts);   // cap SL distance
            double risk      = entry - stopLoss;
            double takeProfit = entry + risk * rewardRatio;

            return Signal.builder()
                    .type(SignalType.BUY)
                    .regime(MarketRegime.TRENDING_UP)
                    .strategyName(name())
                    .entry(entry)
                    .stopLoss(stopLoss)
                    .takeProfit(takeProfit)
                    .rrRatio(rewardRatio)
                    .reason(buildReason("LONG", curEma9, curEma21, curEma200, curAtr, sessionName))
                    .timestamp(ts)
                    .build();
        }

        // SELL
        double entry      = price;
        double rawSl2     = entry + slAtrMultiplier * curAtr;
        double stopLoss   = Math.min(rawSl2, entry + maxSlPts);     // cap SL distance
        double risk       = stopLoss - entry;
        double takeProfit = entry - risk * rewardRatio;

        return Signal.builder()
                .type(SignalType.SELL)
                .regime(MarketRegime.TRENDING_DOWN)
                .strategyName(name())
                .entry(entry)
                .stopLoss(stopLoss)
                .takeProfit(takeProfit)
                .rrRatio(rewardRatio)
                .reason(buildReason("SHORT", curEma9, curEma21, curEma200, curAtr, sessionName))
                .timestamp(ts)
                .build();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String buildReason(String direction, double ema9, double ema21,
                               double ema200, double atr, String session) {
        return String.format(
                "EMA9(%.2f) x EMA21(%.2f) %s | EMA200=%.2f | ATR=%.2f | Session=%s",
                ema9, ema21, direction, ema200, atr, session);
    }
}
