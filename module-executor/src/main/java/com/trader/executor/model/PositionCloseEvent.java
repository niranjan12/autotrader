package com.trader.executor.model;

import lombok.Builder;
import lombok.Data;

/**
 * Fired by PositionMonitor when a position hits its SL or TP.
 */
@Data
@Builder
public class PositionCloseEvent {

    private final Long        dbTradeId;
    private final Long        brokerPositionId;
    private final String      symbol;
    private final String      direction;
    private final double      exitPrice;
    private final CloseReason reason;
    private final long        closeTimestamp;

    /** WIN if TP hit, LOSS if SL hit */
    public String outcome() {
        return reason == CloseReason.TP_HIT ? "WIN" : "LOSS";
    }
}
