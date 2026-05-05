package com.trader.strategy.model;

import lombok.Builder;
import lombok.Data;

/**
 * A swing high or swing low detected in price action.
 * Swing highs = liquidity resting above (buy stops)
 * Swing lows  = liquidity resting below (sell stops)
 */
@Data
@Builder
public class SwingPoint {

    public enum Type { HIGH, LOW }

    private final Type   type;
    private final double price;
    private final long   timestamp;
    private final int    index;      // index in the candle list

    /** True if this swing point has been swept (price violated it) */
    private boolean swept;

    public boolean isHigh() { return type == Type.HIGH; }
    public boolean isLow()  { return type == Type.LOW; }

    @Override
    public String toString() {
        return String.format("SwingPoint{%s @ %.2f%s}", type, price, swept ? " [SWEPT]" : "");
    }
}
