package com.trader.strategy.indicator;

/**
 * Output of the SuperTrendedMaIndicator.
 *
 * Arrays are parallel to the input candle list.
 * NaN = not yet computable (warmup period).
 */
public class SuperTrendedMaResult {

    /** MA series (e.g. EMA(100)) */
    private final double[] ma;

    /** Upper support band — trails up, acts as SL for longs */
    private final double[] up;

    /** Lower resistance band — trails down, acts as SL for shorts */
    private final double[] dn;

    /** Trend direction: +1 = bullish, -1 = bearish */
    private final int[] trend;

    public SuperTrendedMaResult(double[] ma, double[] up, double[] dn, int[] trend) {
        this.ma    = ma;
        this.up    = up;
        this.dn    = dn;
        this.trend = trend;
    }

    // ── Accessors ────────────────────────────────────────────────────────────

    public double[] getMa()    { return ma; }
    public double[] getUp()    { return up; }
    public double[] getDn()    { return dn; }
    public int[]    getTrend() { return trend; }

    /** Latest up-band value (SL for a long trade) */
    public double latestUp() {
        return up[up.length - 1];
    }

    /** Latest dn-band value (SL for a short trade) */
    public double latestDn() {
        return dn[dn.length - 1];
    }

    /** Latest MA value */
    public double latestMa() {
        return ma[ma.length - 1];
    }

    /** Latest trend direction: +1 or -1 */
    public int latestTrend() {
        return trend[trend.length - 1];
    }

    /**
     * BUY signal: trend just flipped from -1 to +1 on the last candle.
     * Requires at least 2 trend values.
     */
    public boolean latestIsBuy() {
        int n = trend.length;
        if (n < 2) return false;
        return trend[n - 1] == 1 && trend[n - 2] == -1;
    }

    /**
     * SELL signal: trend just flipped from +1 to -1 on the last candle.
     * Requires at least 2 trend values.
     */
    public boolean latestIsSell() {
        int n = trend.length;
        if (n < 2) return false;
        return trend[n - 1] == -1 && trend[n - 2] == 1;
    }
}
