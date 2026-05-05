package com.trader.backtest;

import lombok.Builder;
import lombok.Data;

/**
 * Immutable record of a single simulated backtest trade.
 */
@Data
@Builder
public class BacktestTrade {

    private final String direction;      // "LONG" or "SHORT"
    private final double entry;
    private final double stopLoss;
    private final double takeProfit;
    private final double exitPrice;
    private final String outcome;        // "WIN", "LOSS", "BREAKEVEN"
    private final long   entryEpoch;     // signal candle close (epoch seconds UTC)
    private final long   exitEpoch;      // exit candle close (epoch seconds UTC)
    private final double pnlPoints;
    private final String session;
    private final String regime;
    private final String reason;
    private final String strategyName;
}
