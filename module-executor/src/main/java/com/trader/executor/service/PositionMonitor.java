package com.trader.executor.service;

import com.trader.candle.model.Candle;
import com.trader.executor.model.CloseReason;
import com.trader.executor.model.Position;
import com.trader.executor.model.PositionCloseEvent;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks all open positions in memory and detects SL/TP hits
 * against incoming closed candles.
 *
 * SL always takes priority: if both SL and TP are crossed in the same candle
 * (e.g. a gap or highly volatile bar), the trade is closed at SL (conservative).
 *
 * Thread-safe — uses ConcurrentHashMap since candle callbacks may arrive
 * from a background WebSocket thread.
 */
@Slf4j
@Component
public class PositionMonitor {

    private final ConcurrentHashMap<Long, Position> openPositions = new ConcurrentHashMap<>();

    // ── Open ──────────────────────────────────────────────────────────────────

    /**
     * Registers a new open position for monitoring.
     *
     * @param dbTradeId        row id from trade_log
     * @param signal           the signal that triggered the trade
     * @param brokerPositionId null for paper-simulated trades
     * @param openTimestamp    epoch seconds of the signal candle
     */
    public void open(Long dbTradeId, Signal signal, Long brokerPositionId,
                     String symbol, long openTimestamp) {
        Position pos = Position.builder()
                .dbTradeId(dbTradeId)
                .brokerPositionId(brokerPositionId)
                .symbol(symbol)
                .direction(signal.getType() == SignalType.BUY ? "LONG" : "SHORT")
                .entryPrice(signal.getEntry())
                .stopLoss(signal.getStopLoss())
                .takeProfit(signal.getTakeProfit())
                .openTimestamp(openTimestamp)
                .build();

        openPositions.put(dbTradeId, pos);
        log.info("Position opened → id={} {} {} entry={:.2f} SL={:.2f} TP={:.2f}",
                dbTradeId, pos.getDirection(), symbol,
                pos.getEntryPrice(), pos.getStopLoss(), pos.getTakeProfit());
    }

    // ── Check ─────────────────────────────────────────────────────────────────

    /**
     * Checks all open positions against the latest closed candle.
     * Removes and returns any positions that hit their SL or TP.
     */
    public List<PositionCloseEvent> check(Candle candle) {
        List<PositionCloseEvent> closed = new ArrayList<>();

        openPositions.forEach((id, pos) -> {
            PositionCloseEvent event = evaluate(pos, candle);
            if (event != null) {
                closed.add(event);
            }
        });

        // Remove closed positions
        closed.forEach(e -> openPositions.remove(e.getDbTradeId()));
        return closed;
    }

    // ── State ─────────────────────────────────────────────────────────────────

    public boolean hasOpenPosition()  { return !openPositions.isEmpty(); }
    public int     openPositionCount(){ return openPositions.size(); }

    /**
     * Checks all open positions for EMA-based exit.
     * Used by EMA200_BREAKOUT strategy — exits when price closes back through EMA200.
     *
     * LONG  → exit if candle close < emaValue (price fell back below EMA)
     * SHORT → exit if candle close > emaValue (price rose back above EMA)
     */
    public List<PositionCloseEvent> checkEmaExit(Candle candle, double emaValue) {
        List<PositionCloseEvent> closed = new ArrayList<>();

        openPositions.forEach((id, pos) -> {
            boolean longExited  = pos.isLong()  && candle.getClose() < emaValue;
            boolean shortExited = !pos.isLong() && candle.getClose() > emaValue;

            if (longExited || shortExited) {
                closed.add(closeEvent(pos, candle.getClose(), CloseReason.EMA_EXIT, candle.getTimestamp()));
            }
        });

        closed.forEach(e -> openPositions.remove(e.getDbTradeId()));
        return closed;
    }

    // ── Logic ─────────────────────────────────────────────────────────────────

    private PositionCloseEvent evaluate(Position pos, Candle candle) {
        double lo = candle.getLow();
        double hi = candle.getHigh();

        if (pos.isLong()) {
            // SL check first (conservative)
            if (lo <= pos.getStopLoss()) {
                return closeEvent(pos, pos.getStopLoss(), CloseReason.SL_HIT, candle.getTimestamp());
            }
            // TP check — skip if takeProfit is 0 (no TP set, e.g. EMA200_BREAKOUT)
            if (pos.getTakeProfit() > 0 && hi >= pos.getTakeProfit()) {
                return closeEvent(pos, pos.getTakeProfit(), CloseReason.TP_HIT, candle.getTimestamp());
            }
        } else {
            // SHORT
            if (hi >= pos.getStopLoss()) {
                return closeEvent(pos, pos.getStopLoss(), CloseReason.SL_HIT, candle.getTimestamp());
            }
            // TP check — skip if takeProfit is 0 (no TP set, e.g. EMA200_BREAKOUT)
            if (pos.getTakeProfit() > 0 && lo <= pos.getTakeProfit()) {
                return closeEvent(pos, pos.getTakeProfit(), CloseReason.TP_HIT, candle.getTimestamp());
            }
        }
        return null;
    }

    private PositionCloseEvent closeEvent(Position pos, double exitPrice,
                                          CloseReason reason, long ts) {
        log.info("Position hit {} → id={} {} exitPrice={:.2f} ({})",
                reason, pos.getDbTradeId(), pos.getDirection(), exitPrice, reason);
        return PositionCloseEvent.builder()
                .dbTradeId(pos.getDbTradeId())
                .brokerPositionId(pos.getBrokerPositionId())
                .symbol(pos.getSymbol())
                .direction(pos.getDirection())
                .exitPrice(exitPrice)
                .reason(reason)
                .closeTimestamp(ts)
                .build();
    }
}
