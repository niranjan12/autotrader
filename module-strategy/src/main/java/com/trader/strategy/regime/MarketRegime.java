package com.trader.strategy.regime;

/**
 * Represents the current mood/condition of the market.
 * Detected from 1h candles and used to select the appropriate strategy.
 */
public enum MarketRegime {

    TRENDING_UP(   "Trending Up",    "Market making HH + HL — bullish bias"),
    TRENDING_DOWN( "Trending Down",  "Market making LH + LL — bearish bias"),
    RANGING(       "Ranging",        "Price bouncing between equal highs and lows"),
    BREAKOUT(      "Breakout",       "Tight consolidation with expansion likely"),
    AVOID(         "Avoid",          "High volatility / news — no clean setups");

    public final String label;
    public final String description;

    MarketRegime(String label, String description) {
        this.label       = label;
        this.description = description;
    }

    public boolean isTrending() {
        return this == TRENDING_UP || this == TRENDING_DOWN;
    }

    public boolean isBullish() {
        return this == TRENDING_UP;
    }

    public boolean isBearish() {
        return this == TRENDING_DOWN;
    }

    public boolean isTradeable() {
        return this != AVOID;
    }

    @Override
    public String toString() { return label; }
}
