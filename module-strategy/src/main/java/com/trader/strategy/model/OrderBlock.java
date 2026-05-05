package com.trader.strategy.model;

import lombok.Builder;
import lombok.Data;

/**
 * An Order Block — the last opposing candle before a strong impulsive move.
 *
 * Bullish OB: last bearish candle before a strong move UP  → buy zone
 * Bearish OB: last bullish candle before a strong move DOWN → sell zone
 */
@Data
@Builder
public class OrderBlock {

    public enum Type { BULLISH, BEARISH }

    private final Type   type;

    /** Top of the OB zone */
    private final double high;

    /** Bottom of the OB zone */
    private final double low;

    /** Midpoint of the OB zone */
    private final double mid;

    private final long   timestamp;
    private final int    index;

    /** Strength = size of the impulse move that created this OB */
    private final double impulseSize;

    /** True if price has already returned into this OB zone (mitigated) */
    private boolean mitigated;

    public boolean isBullish()  { return type == Type.BULLISH; }
    public boolean isBearish()  { return type == Type.BEARISH; }

    /** Returns true if the given price is inside the OB zone */
    public boolean contains(double price) {
        return price >= low && price <= high;
    }

    /** Returns true if price is near the OB (within tolerance %) */
    public boolean isNear(double price, double tolerancePct) {
        double tolerance = (high - low) * tolerancePct;
        return price >= (low - tolerance) && price <= (high + tolerance);
    }

    @Override
    public String toString() {
        return String.format("OrderBlock{%s %.2f-%.2f impulse=%.2f%s}",
                type, low, high, impulseSize, mitigated ? " [MITIGATED]" : "");
    }
}
