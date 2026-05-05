package com.trader.strategy.strategies;

import com.trader.candle.model.Candle;
import com.trader.strategy.regime.MarketRegime;
import com.trader.strategy.signal.Signal;

import java.util.List;
import java.util.Set;

/**
 * Contract for all trading strategies.
 * Each strategy is responsible for analysing candles and producing a signal.
 */
public interface Strategy {

    /** Unique strategy name */
    String name();

    /** Market regimes this strategy is designed for */
    Set<MarketRegime> supportedRegimes();

    /**
     * Analyse candles and produce a signal.
     *
     * @param candles15m  15m candles for entry detection
     * @param candles1h   1h candles for structure context
     * @param regime      current detected market regime
     * @return Signal (BUY / SELL / WAIT)
     */
    Signal analyse(List<Candle> candles15m, List<Candle> candles1h, MarketRegime regime);
}
