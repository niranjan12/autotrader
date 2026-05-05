package com.trader.strategy.signal;

import com.trader.strategy.regime.MarketRegime;
import lombok.Builder;
import lombok.Data;

/**
 * A trading signal produced by a strategy.
 * Contains entry, SL, TP and the reasoning behind the trade.
 */
@Data
@Builder
public class Signal {

    private final SignalType   type;
    private final MarketRegime regime;

    /** Strategy that generated this signal */
    private final String strategyName;

    /** Entry price */
    private final double entry;

    /** Stop loss price */
    private final double stopLoss;

    /** Take profit price */
    private final double takeProfit;

    /** Risk:Reward ratio */
    private final double rrRatio;

    /** Human-readable explanation of the setup */
    private final String reason;

    /** Unix epoch seconds of the signal candle */
    private final long timestamp;

    public static Signal wait(String reason) {
        return Signal.builder()
                .type(SignalType.WAIT)
                .reason(reason)
                .entry(0).stopLoss(0).takeProfit(0).rrRatio(0)
                .build();
    }

    public boolean isActionable() {
        return type == SignalType.BUY || type == SignalType.SELL;
    }

    @Override
    public String toString() {
        if (!isActionable()) return "Signal{WAIT — " + reason + "}";
        return String.format("Signal{%s entry=%.2f SL=%.2f TP=%.2f RR=1:%.1f strategy=%s}",
                type, entry, stopLoss, takeProfit, rrRatio, strategyName);
    }
}
