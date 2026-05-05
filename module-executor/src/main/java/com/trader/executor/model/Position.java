package com.trader.executor.model;

import lombok.Builder;
import lombok.Data;

/**
 * An in-memory representation of an open trade position.
 * Exists for both paper-simulated and live (real broker) trades.
 */
@Data
@Builder
public class Position {

    /** ID of the matching row in trade_log */
    private final Long   dbTradeId;

    /** Broker-side position ID — null for paper-simulated trades */
    private final Long   brokerPositionId;

    private final String symbol;

    /** "LONG" or "SHORT" */
    private final String direction;

    private final double entryPrice;
    private final double stopLoss;
    private final double takeProfit;

    /** Epoch seconds when the position was opened */
    private final long   openTimestamp;

    public boolean isLong()  { return "LONG".equalsIgnoreCase(direction); }
    public boolean isShort() { return "SHORT".equalsIgnoreCase(direction); }
}
