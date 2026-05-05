package com.trader.strategy;

import com.trader.candle.model.Candle;
import com.trader.strategy.indicator.MaCalculator;
import com.trader.strategy.indicator.MaType;
import com.trader.strategy.regime.MarketRegime;
import com.trader.strategy.regime.RegimeDetector;
import com.trader.strategy.regime.RegimeResult;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.strategies.Strategy;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The central decision maker.
 *
 * Flow:
 *   1. Detect market regime from 1h candles
 *   2. Select the best matching strategy for that regime
 *   3. Run the strategy on 15m candles
 *   4. Return the signal (BUY / SELL / WAIT)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StrategyEngine {

    private final RegimeDetector   regimeDetector;
    private final List<Strategy>   strategies;

    /** Name → Strategy lookup, built once at startup. */
    private Map<String, Strategy>  strategyByName;

    @PostConstruct
    void init() {
        strategyByName = strategies.stream()
                .collect(Collectors.toMap(Strategy::name, s -> s));
        log.info("Registered strategies: {}", strategyByName.keySet());
    }

    /**
     * Evaluates current market conditions and returns a trading signal.
     *
     * @param candles15m  recent 15m candles (50+ recommended)
     * @param candles1h   recent 1h candles (20+ recommended)
     * @return Signal — BUY, SELL, or WAIT with full reasoning
     */
    public Signal evaluate(List<Candle> candles15m, List<Candle> candles1h) {
        // Step 1 — Detect market regime
        RegimeResult regimeResult = regimeDetector.detect(candles1h);
        MarketRegime regime       = regimeResult.getRegime();

        log.info("Regime detected: {} | In session: {} | Volatility: {:.2f}x",
                regime, regimeResult.isInSession(), regimeResult.getVolatilityRatio());

        // Step 2 — Don't trade if regime is AVOID
        if (regime == MarketRegime.AVOID) {
            return Signal.wait("Regime: AVOID — " + regimeResult.getReason());
        }

        // Step 3 — Don't trade outside sessions
        if (!regimeResult.isInSession()) {
            return Signal.wait("Outside trading session (London/NY only)");
        }

        // Step 4 — Select matching strategy
        Optional<Strategy> selected = strategies.stream()
                .filter(s -> s.supportedRegimes().contains(regime))
                .findFirst();

        if (selected.isEmpty()) {
            return Signal.wait("No strategy available for regime: " + regime);
        }

        Strategy strategy = selected.get();
        log.info("Selected strategy: {} for regime: {}", strategy.name(), regime);

        // Step 5 — Run strategy
        Signal signal = strategy.analyse(candles15m, candles1h, regime);
        log.info("Signal: {}", signal);

        return signal;
    }

    /**
     * Evaluates the STEMA + 200 MA strategy directly on 3m candles.
     * Bypasses the RegimeDetector — the strategy self-assesses trend via the 200 MA.
     *
     * @param candles3m  recent 3-minute candles (250+ recommended)
     * @return Signal — BUY, SELL, or WAIT with full reasoning
     */
    public Signal evaluateStema(List<Candle> candles3m) {
        return strategies.stream()
                .filter(s -> s.name().equals("TRIPLE_EMA_ATR"))
                .findFirst()
                .map(s -> s.analyse(candles3m, List.of(), null))
                .orElse(Signal.wait("TRIPLE_EMA_ATR strategy not found — check component scan"));
    }

    /**
     * Evaluates a named setup directly, bypassing regime detection.
     * Used for TRIPLE_EMA_ATR, PDHL_BREAKOUT, ORB, and any future setup-based strategies.
     *
     * @param setupName  strategy name matching {@link Strategy#name()} (from trading.setup config)
     * @param candles    rolling candle buffer passed as both the 15m and context slots
     * @return Signal — BUY, SELL, or WAIT
     */
    public Signal evaluateSetup(String setupName, List<Candle> candles) {
        Strategy strategy = strategyByName.get(setupName);
        if (strategy == null) {
            return Signal.wait("Unknown setup '" + setupName + "' — check trading.setup in application.yml");
        }
        Signal signal = strategy.analyse(candles, candles, null);
        log.debug("Setup [{}] → {}", setupName, signal);
        return signal;
    }

    /** Returns the current regime without running a strategy */
    public RegimeResult detectRegime(List<Candle> candles1h) {
        return regimeDetector.detect(candles1h);
    }

    /**
     * Returns the current EMA(200) value from the candle buffer.
     * Used by EMA200_BREAKOUT exit logic in the executor.
     *
     * @return EMA200 value, or NaN if buffer is too short
     */
    public double currentEma200(List<Candle> candles) {
        if (candles.size() < 200) return Double.NaN;
        double[] closes = candles.stream().mapToDouble(Candle::getClose).toArray();
        double[] ema    = MaCalculator.calculate(closes, 200, MaType.EMA);
        return ema[ema.length - 1];
    }
}
