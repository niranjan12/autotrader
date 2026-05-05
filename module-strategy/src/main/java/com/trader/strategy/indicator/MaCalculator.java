package com.trader.strategy.indicator;

import java.util.Arrays;

/**
 * Calculates moving averages as an exact Java port of the Pine Script functions.
 *
 * All methods take a double[] of source values (e.g. close prices) and return
 * a double[] of the same length.  Values that cannot yet be computed (warmup)
 * are set to Double.NaN.
 *
 * Pine Script reference:
 *   SMA   → ta.sma
 *   EMA   → ta.ema
 *   WMA   → ta.wma
 *   DEMA  → 2*EMA - EMA(EMA)
 *   TMA   → sma(sma(src, ceil(len/2)), floor(len/2)+1)
 *   VAR   → Var_Func (VIDYA)
 *   WWMA  → Welles Wilder MA
 *   ZLEMA → Zero-Lag EMA
 *   TSF   → linreg + slope projection
 *   HULL  → wma(2*wma(src,len/2)-wma(src,len), round(sqrt(len)))
 *   TILL  → Tillson T3
 */
public final class MaCalculator {

    private MaCalculator() {}

    /** Dispatch to the correct MA implementation */
    public static double[] calculate(double[] src, int length, MaType type) {
        return calculate(src, length, type, 0.7);
    }

    public static double[] calculate(double[] src, int length, MaType type, double t3Factor) {
        return switch (type) {
            case SMA   -> sma(src, length);
            case EMA   -> ema(src, length);
            case WMA   -> wma(src, length);
            case DEMA  -> dema(src, length);
            case TMA   -> tma(src, length);
            case VAR   -> var(src, length);
            case WWMA  -> wwma(src, length);
            case ZLEMA -> zlema(src, length);
            case TSF   -> tsf(src, length);
            case HULL  -> hull(src, length);
            case TILL  -> till(src, length, t3Factor);
        };
    }

    // ── SMA ──────────────────────────────────────────────────────────────────

    public static double[] sma(double[] src, int length) {
        int n = src.length;
        double[] result = nanArray(n);
        for (int i = length - 1; i < n; i++) {
            double sum = 0;
            for (int j = 0; j < length; j++) sum += src[i - j];
            result[i] = sum / length;
        }
        return result;
    }

    // ── EMA ──────────────────────────────────────────────────────────────────

    public static double[] ema(double[] src, int length) {
        int n = src.length;
        double[] result = nanArray(n);
        double alpha = 2.0 / (length + 1);
        // Seed with SMA of first `length` values
        double seed = 0;
        int seedStart = -1;
        for (int i = 0; i < n; i++) {
            if (!Double.isNaN(src[i])) {
                if (seedStart < 0) seedStart = i;
                if (i - seedStart + 1 == length) {
                    // Compute seed SMA
                    double s = 0;
                    for (int j = seedStart; j <= i; j++) s += src[j];
                    seed = s / length;
                    result[i] = seed;
                } else if (i - seedStart + 1 > length) {
                    result[i] = alpha * src[i] + (1 - alpha) * result[i - 1];
                }
            }
        }
        return result;
    }

    // ── WMA ──────────────────────────────────────────────────────────────────

    public static double[] wma(double[] src, int length) {
        int n = src.length;
        double[] result = nanArray(n);
        double denom = length * (length + 1) / 2.0;
        for (int i = length - 1; i < n; i++) {
            double sum = 0;
            for (int j = 0; j < length; j++) sum += src[i - j] * (length - j);
            result[i] = sum / denom;
        }
        return result;
    }

    // ── DEMA ─────────────────────────────────────────────────────────────────

    public static double[] dema(double[] src, int length) {
        double[] e1 = ema(src, length);
        double[] e2 = ema(e1, length);
        int n = src.length;
        double[] result = nanArray(n);
        for (int i = 0; i < n; i++) {
            if (!Double.isNaN(e1[i]) && !Double.isNaN(e2[i])) {
                result[i] = 2 * e1[i] - e2[i];
            }
        }
        return result;
    }

    // ── TMA ──────────────────────────────────────────────────────────────────
    // Pine: ta.sma(ta.sma(src, ceil(len/2)), floor(len/2)+1)

    public static double[] tma(double[] src, int length) {
        int len1 = (int) Math.ceil(length / 2.0);
        int len2 = (int) Math.floor(length / 2.0) + 1;
        return sma(sma(src, len1), len2);
    }

    // ── VAR (VIDYA) ──────────────────────────────────────────────────────────

    public static double[] var(double[] src, int length) {
        int n = src.length;
        double[] result = nanArray(n);
        double valpha = 2.0 / (length + 1);
        // Pine uses sum over 9 bars (hardcoded in Var_Func)
        int sumLen = 9;
        for (int i = sumLen; i < n; i++) {
            double vUD = 0, vDD = 0;
            for (int j = 0; j < sumLen; j++) {
                int idx = i - j;
                if (idx > 0) {
                    double diff = src[idx] - src[idx - 1];
                    if (diff > 0) vUD += diff;
                    else if (diff < 0) vDD += -diff;
                }
            }
            double total = vUD + vDD;
            double vCMO = total == 0 ? 0 : (vUD - vDD) / total;
            double w = valpha * Math.abs(vCMO);
            double prev = Double.isNaN(result[i - 1]) ? src[i] : result[i - 1];
            result[i] = w * src[i] + (1 - w) * prev;
        }
        return result;
    }

    // ── WWMA (Welles Wilder) ─────────────────────────────────────────────────

    public static double[] wwma(double[] src, int length) {
        int n = src.length;
        double[] result = nanArray(n);
        double wwalpha = 1.0 / length;
        result[0] = src[0];
        for (int i = 1; i < n; i++) {
            double prev = Double.isNaN(result[i - 1]) ? src[i] : result[i - 1];
            result[i] = wwalpha * src[i] + (1 - wwalpha) * prev;
        }
        return result;
    }

    // ── ZLEMA (Zero-Lag EMA) ─────────────────────────────────────────────────

    public static double[] zlema(double[] src, int length) {
        int n = src.length;
        int lag = (length % 2 == 0) ? length / 2 : (length - 1) / 2;
        double[] adjusted = new double[n];
        for (int i = 0; i < n; i++) {
            int lagIdx = i - lag;
            double lagVal = lagIdx >= 0 ? src[lagIdx] : src[0];
            adjusted[i] = src[i] + (src[i] - lagVal);
        }
        return ema(adjusted, length);
    }

    // ── TSF (Time Series Forecast) ───────────────────────────────────────────

    public static double[] tsf(double[] src, int length) {
        int n = src.length;
        double[] result = nanArray(n);
        for (int i = length - 1; i < n; i++) {
            // linreg at offset 0 and 1
            double lrc  = linreg(src, i, length, 0);
            double lrc1 = linreg(src, i, length, 1);
            result[i] = lrc + (lrc - lrc1);
        }
        return result;
    }

    private static double linreg(double[] src, int endIdx, int length, int offset) {
        // Least-squares linear regression over [endIdx-length+1 .. endIdx], forecast at -offset
        double sumX = 0, sumY = 0, sumXY = 0, sumX2 = 0;
        for (int i = 0; i < length; i++) {
            double x = i;
            double y = src[endIdx - (length - 1 - i)];
            sumX += x; sumY += y; sumXY += x * y; sumX2 += x * x;
        }
        double denom = length * sumX2 - sumX * sumX;
        if (denom == 0) return src[endIdx];
        double slope     = (length * sumXY - sumX * sumY) / denom;
        double intercept = (sumY - slope * sumX) / length;
        return intercept + slope * (length - 1 - offset);
    }

    // ── HULL ─────────────────────────────────────────────────────────────────

    public static double[] hull(double[] src, int length) {
        int half = length / 2;
        int sqrtLen = (int) Math.round(Math.sqrt(length));
        double[] wmaHalf  = wma(src, half);
        double[] wmaFull  = wma(src, length);
        int n = src.length;
        double[] diff = new double[n];
        for (int i = 0; i < n; i++) {
            diff[i] = Double.isNaN(wmaHalf[i]) || Double.isNaN(wmaFull[i])
                    ? Double.NaN
                    : 2 * wmaHalf[i] - wmaFull[i];
        }
        return wma(diff, sqrtLen);
    }

    // ── TILL (Tillson T3) ────────────────────────────────────────────────────

    public static double[] till(double[] src, int length, double t3a1) {
        double[] e1 = ema(src, length);
        double[] e2 = ema(e1, length);
        double[] e3 = ema(e2, length);
        double[] e4 = ema(e3, length);
        double[] e5 = ema(e4, length);
        double[] e6 = ema(e5, length);

        double c1 = -t3a1 * t3a1 * t3a1;
        double c2 =  3 * t3a1 * t3a1 + 3 * t3a1 * t3a1 * t3a1;
        double c3 = -6 * t3a1 * t3a1 - 3 * t3a1 - 3 * t3a1 * t3a1 * t3a1;
        double c4 =  1 + 3 * t3a1 + t3a1 * t3a1 * t3a1 + 3 * t3a1 * t3a1;

        int n = src.length;
        double[] result = nanArray(n);
        for (int i = 0; i < n; i++) {
            if (!anyNan(e3[i], e4[i], e5[i], e6[i])) {
                result[i] = c1 * e6[i] + c2 * e5[i] + c3 * e4[i] + c4 * e3[i];
            }
        }
        return result;
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static double[] nanArray(int size) {
        double[] arr = new double[size];
        Arrays.fill(arr, Double.NaN);
        return arr;
    }

    private static boolean anyNan(double... values) {
        for (double v : values) if (Double.isNaN(v)) return true;
        return false;
    }
}
