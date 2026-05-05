package com.trader.strategy.indicator;

import com.trader.candle.model.Candle;

import java.util.Arrays;
import java.util.List;

/**
 * SuperTrended Moving Average indicator — Java port of the Pine Script:
 *
 *   MA   = getMA(close, length)           // EMA(100) by default
 *   atr  = ta.atr(atrPeriod)             // Wilder ATR
 *   up   = MA - atrMult * atr            // support band
 *   up  := close[1] > up[1] ? max(up, up[1]) : up   // trails up
 *   dn   = MA + atrMult * atr            // resistance band
 *   dn  := close[1] < dn[1] ? min(dn, dn[1]) : dn   // trails down
 *   trend := trend == -1 and close > dn[1] ? 1 :
 *            trend ==  1 and close < up[1] ? -1 : trend
 *   buySignal  = trend == 1  and trend[1] == -1
 *   sellSignal = trend == -1 and trend[1] ==  1
 */
public final class SuperTrendedMaIndicator {

    private SuperTrendedMaIndicator() {}

    /**
     * Calculate with default Tillson T3 factor of 0.7.
     */
    public static SuperTrendedMaResult calculate(
            List<Candle> candles,
            MaType maType,
            int maLength,
            int atrPeriod,
            double atrMult) {
        return calculate(candles, maType, maLength, atrPeriod, atrMult, 0.7);
    }

    public static SuperTrendedMaResult calculate(
            List<Candle> candles,
            MaType maType,
            int maLength,
            int atrPeriod,
            double atrMult,
            double t3Factor) {

        int n = candles.size();

        // Extract close prices
        double[] close = new double[n];
        for (int i = 0; i < n; i++) close[i] = candles.get(i).getClose();

        // Step 1: Calculate the chosen MA
        double[] ma = MaCalculator.calculate(close, maLength, maType, t3Factor);

        // Step 2: Calculate ATR (Wilder's)
        double[] atr = AtrIndicator.calculate(candles, atrPeriod);

        // Step 3: Compute raw up/dn bands and apply trailing logic
        double[] up    = new double[n];
        double[] dn    = new double[n];
        int[]    trend = new int[n];

        Arrays.fill(up, Double.NaN);
        Arrays.fill(dn, Double.NaN);

        // Initial trend = 1 (Pine: var trend = 1)
        trend[0] = 1;

        for (int i = 0; i < n; i++) {
            if (Double.isNaN(ma[i]) || Double.isNaN(atr[i])) {
                // Warmup: carry forward defaults
                up[i]    = Double.isNaN(ma[i]) ? 0 : ma[i] - atrMult * atr[i];
                dn[i]    = Double.isNaN(ma[i]) ? 0 : ma[i] + atrMult * atr[i];
                trend[i] = (i > 0) ? trend[i - 1] : 1;
                continue;
            }

            double rawUp = ma[i] - atrMult * atr[i];
            double rawDn = ma[i] + atrMult * atr[i];

            if (i == 0) {
                up[i]    = rawUp;
                dn[i]    = rawDn;
                trend[i] = 1;
                continue;
            }

            double prevClose = candles.get(i - 1).getClose();

            // Trail up: only rises, never drops (while prev close > prev up)
            up[i] = (prevClose > up[i - 1]) ? Math.max(rawUp, up[i - 1]) : rawUp;

            // Trail dn: only falls, never rises (while prev close < prev dn)
            dn[i] = (prevClose < dn[i - 1]) ? Math.min(rawDn, dn[i - 1]) : rawDn;

            // Trend flip
            double curClose = close[i];
            int prevTrend   = trend[i - 1];

            if (prevTrend == -1 && curClose > dn[i - 1]) {
                trend[i] = 1;
            } else if (prevTrend == 1 && curClose < up[i - 1]) {
                trend[i] = -1;
            } else {
                trend[i] = prevTrend;
            }
        }

        return new SuperTrendedMaResult(ma, up, dn, trend);
    }
}
