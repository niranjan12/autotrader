package com.trader.backtest;

import com.trader.candle.model.Candle;
import com.trader.strategy.filter.SessionFilter;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;

import java.util.Optional;

/**
 * Simulates a single open position during backtesting.
 *
 * SL/TP detection mirrors PositionMonitor.evaluate():
 *   - SL takes priority if both SL and TP are crossed in the same candle.
 *   - Exit price is exactly the SL or TP level (not candle open/close).
 */
public class BacktestPositionSimulator {

    // ── Open position state ───────────────────────────────────────────────────

    private boolean active = false;
    private String  direction;
    private double  entry;
    private double  stopLoss;
    private double  takeProfit;
    private long    entryEpoch;
    private String  session;
    private String  regime;
    private String  reason;
    private String  strategyName;

    // ── API ───────────────────────────────────────────────────────────────────

    public boolean hasOpenPosition() {
        return active;
    }

    /**
     * Opens a simulated position from the given signal.
     */
    public void open(Signal signal) {
        active       = true;
        direction    = signal.getType() == SignalType.BUY ? "LONG" : "SHORT";
        entry        = signal.getEntry();
        stopLoss     = signal.getStopLoss();
        takeProfit   = signal.getTakeProfit();
        entryEpoch   = signal.getTimestamp();
        session      = SessionFilter.sessionName(signal.getTimestamp());
        regime       = signal.getRegime() != null ? signal.getRegime().toString() : "";
        reason       = signal.getReason();
        strategyName = signal.getStrategyName();
    }

    /**
     * Checks the current open position against a closed candle.
     * Returns a completed BacktestTrade if SL or TP was hit, empty otherwise.
     */
    public Optional<BacktestTrade> check(Candle candle) {
        if (!active) return Optional.empty();

        double lo = candle.getLow();
        double hi = candle.getHigh();
        long   ts = candle.getTimestamp();

        if ("LONG".equals(direction)) {
            if (lo <= stopLoss)                          return Optional.of(close(stopLoss,   "LOSS", ts));
            if (takeProfit > 0 && hi >= takeProfit)      return Optional.of(close(takeProfit, "WIN",  ts));
        } else {
            if (hi >= stopLoss)                          return Optional.of(close(stopLoss,   "LOSS", ts));
            if (takeProfit > 0 && lo <= takeProfit)      return Optional.of(close(takeProfit, "WIN",  ts));
        }
        return Optional.empty();
    }

    /**
     * EMA-based exit for EMA200_BREAKOUT strategy.
     * LONG  exits when candle close drops back below EMA200.
     * SHORT exits when candle close rises back above EMA200.
     */
    public Optional<BacktestTrade> checkEmaExit(Candle candle, double emaValue) {
        if (!active) return Optional.empty();

        boolean longExited  = "LONG".equals(direction)  && candle.getClose() < emaValue;
        boolean shortExited = "SHORT".equals(direction) && candle.getClose() > emaValue;

        if (longExited || shortExited) {
            double exitPrice = candle.getClose();
            double pnl = "LONG".equals(direction) ? exitPrice - entry : entry - exitPrice;
            String outcome = pnl > 0 ? "WIN" : "LOSS";
            return Optional.of(close(exitPrice, outcome, candle.getTimestamp()));
        }
        return Optional.empty();
    }

    /**
     * Force-closes the position at the last candle's close price (end of backtest).
     * Outcome is computed from actual P&L.
     */
    public BacktestTrade closeAtMarket(Candle candle) {
        double exitPrice = candle.getClose();
        double pnl = "LONG".equals(direction)
                ? exitPrice - entry
                : entry - exitPrice;
        String outcome = pnl > 0 ? "WIN" : pnl < 0 ? "LOSS" : "BREAKEVEN";
        return close(exitPrice, outcome, candle.getTimestamp());
    }

    // ── Internals ─────────────────────────────────────────────────────────────

    private BacktestTrade close(double exitPrice, String outcome, long exitEpoch) {
        active = false;
        double pnl = "LONG".equals(direction)
                ? exitPrice - entry
                : entry - exitPrice;

        return BacktestTrade.builder()
                .direction(direction)
                .entry(entry)
                .stopLoss(stopLoss)
                .takeProfit(takeProfit)
                .exitPrice(exitPrice)
                .outcome(outcome)
                .entryEpoch(entryEpoch)
                .exitEpoch(exitEpoch)
                .pnlPoints(pnl)
                .session(session)
                .regime(regime)
                .reason(reason)
                .strategyName(strategyName)
                .build();
    }
}
