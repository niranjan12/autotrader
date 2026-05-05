package com.trader.strategy.indicator;

import com.trader.candle.model.Candle;

import java.util.Arrays;
import java.util.List;

/**
 * ATR (Average True Range) calculator.
 *
 * Matches Pine Script's ta.atr() which uses Wilder's Smoothing (RMA):
 *   TR[i]  = max(high - low, |high - close[1]|, |low - close[1]|)
 *   ATR[0] = SMA(TR, period)   ← seed
 *   ATR[i] = (ATR[i-1] * (period-1) + TR[i]) / period
 */
public final class AtrIndicator {

    private AtrIndicator() {}

    /**
     * @return double[] of ATR values, same length as candles.
     *         Values before warmup are NaN.
     */
    public static double[] calculate(List<Candle> candles, int period) {
        int n = candles.size();
        double[] tr  = new double[n];
        double[] atr = new double[n];
        Arrays.fill(atr, Double.NaN);

        // True Range
        tr[0] = candles.get(0).getHigh() - candles.get(0).getLow();
        for (int i = 1; i < n; i++) {
            Candle c    = candles.get(i);
            double prevClose = candles.get(i - 1).getClose();
            tr[i] = Math.max(c.getHigh() - c.getLow(),
                    Math.max(Math.abs(c.getHigh() - prevClose),
                             Math.abs(c.getLow()  - prevClose)));
        }

        // Seed: SMA of first `period` TR values
        if (n < period) return atr;
        double seed = 0;
        for (int i = 0; i < period; i++) seed += tr[i];
        atr[period - 1] = seed / period;

        // Wilder's smoothing
        for (int i = period; i < n; i++) {
            atr[i] = (atr[i - 1] * (period - 1) + tr[i]) / period;
        }
        return atr;
    }
}
