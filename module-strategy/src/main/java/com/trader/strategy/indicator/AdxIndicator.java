package com.trader.strategy.indicator;

import com.trader.candle.model.Candle;

import java.util.Arrays;
import java.util.List;

/**
 * ADX (Average Directional Index) — Java port of Pine Script's ta.adx().
 *
 * Measures trend strength regardless of direction:
 *   ADX < 20 → ranging / choppy market (avoid trading)
 *   ADX 20–25 → weak trend forming
 *   ADX > 25 → trending market (good for EMA cross entries)
 *
 * Calculation (Wilder's smoothing = RMA):
 *   TR       = max(high-low, |high-prevClose|, |low-prevClose|)
 *   DM+      = high-prevHigh if > prevLow-low and > 0, else 0
 *   DM-      = prevLow-low   if > high-prevHigh and > 0, else 0
 *   smoothTR = RMA(TR,  period)
 *   DI+      = 100 × RMA(DM+, period) / smoothTR
 *   DI-      = 100 × RMA(DM-, period) / smoothTR
 *   DX       = 100 × |DI+ - DI-| / (DI+ + DI-)
 *   ADX      = RMA(DX, period)
 */
public final class AdxIndicator {

    private AdxIndicator() {}

    /**
     * @return double[] of ADX values, same length as candles. NaN during warmup.
     */
    public static double[] calculate(List<Candle> candles, int period) {
        int n = candles.size();
        double[] tr   = new double[n];
        double[] dmPlus  = new double[n];
        double[] dmMinus = new double[n];

        // First bar — no previous, seed with simple range
        Candle c0 = candles.get(0);
        tr[0]      = c0.getHigh() - c0.getLow();
        dmPlus[0]  = 0;
        dmMinus[0] = 0;

        for (int i = 1; i < n; i++) {
            Candle cur  = candles.get(i);
            Candle prev = candles.get(i - 1);

            double highDiff = cur.getHigh() - prev.getHigh();
            double lowDiff  = prev.getLow()  - cur.getLow();

            tr[i] = Math.max(cur.getHigh() - cur.getLow(),
                    Math.max(Math.abs(cur.getHigh() - prev.getClose()),
                             Math.abs(cur.getLow()  - prev.getClose())));

            dmPlus[i]  = (highDiff > lowDiff  && highDiff > 0) ? highDiff : 0;
            dmMinus[i] = (lowDiff  > highDiff && lowDiff  > 0) ? lowDiff  : 0;
        }

        // Wilder's RMA smoothing
        double[] smoothTr    = rma(tr,      period);
        double[] smoothDmPos = rma(dmPlus,  period);
        double[] smoothDmNeg = rma(dmMinus, period);

        // DI+ / DI- / DX / ADX
        double[] dx  = new double[n];
        Arrays.fill(dx, Double.NaN);

        for (int i = period - 1; i < n; i++) {
            if (Double.isNaN(smoothTr[i]) || smoothTr[i] == 0) continue;
            double diPos = 100.0 * smoothDmPos[i] / smoothTr[i];
            double diNeg = 100.0 * smoothDmNeg[i] / smoothTr[i];
            double sum   = diPos + diNeg;
            dx[i] = (sum == 0) ? 0 : 100.0 * Math.abs(diPos - diNeg) / sum;
        }

        return rma(dx, period);
    }

    /** Returns the latest ADX value, or NaN if not ready. */
    public static double latest(List<Candle> candles, int period) {
        double[] adx = calculate(candles, period);
        return adx[adx.length - 1];
    }

    // ── Wilder's RMA (Recursive Moving Average) ───────────────────────────────

    private static double[] rma(double[] src, int period) {
        int n = src.length;
        double[] result = new double[n];
        Arrays.fill(result, Double.NaN);

        // Find first non-NaN run of `period` values to seed
        int seedStart = -1;
        for (int i = 0; i <= n - period; i++) {
            boolean allValid = true;
            for (int j = i; j < i + period; j++) {
                if (Double.isNaN(src[j])) { allValid = false; break; }
            }
            if (allValid) { seedStart = i; break; }
        }
        if (seedStart < 0) return result;

        // Seed with SMA
        double seed = 0;
        for (int i = seedStart; i < seedStart + period; i++) seed += src[i];
        result[seedStart + period - 1] = seed / period;

        // Wilder smoothing
        for (int i = seedStart + period; i < n; i++) {
            if (Double.isNaN(src[i])) { result[i] = result[i - 1]; continue; }
            result[i] = (result[i - 1] * (period - 1) + src[i]) / period;
        }
        return result;
    }
}
