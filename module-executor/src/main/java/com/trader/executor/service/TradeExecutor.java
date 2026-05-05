package com.trader.executor.service;

import com.trader.candle.model.Candle;
import com.trader.db.entity.TradeRecord;
import com.trader.db.service.TradeLogStore;
import com.trader.executor.broker.BrokerApiClient;
import com.trader.executor.model.PositionCloseEvent;
import com.trader.strategy.filter.SessionFilter;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Main orchestrator for trade execution.
 *
 * Behaviour is controlled by the live-mode flag (set from CLI --live=true):
 *
 *   live=false (default)
 *     → Opens a "paper simulation" position: logs to DB as PAPER,
 *       monitors SL/TP against candle data, calls logExit() automatically.
 *       No broker API calls are made.
 *
 *   live=true
 *     → Places a real order via BrokerApiClient, logs to DB as LIVE,
 *       still monitors SL/TP locally (since broker handles them server-side,
 *       local monitoring keeps our DB in sync), calls logExit() on hit.
 *
 * Usage pattern (called from CliCommandHandler on each closed 3m candle):
 *
 *   List<PositionCloseEvent> exits = executor.onCandle(candle);   // check exits first
 *   if (signal.isActionable()) executor.onSignal(signal, symbol, candle.getTimestamp());
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TradeExecutor {

    private final PositionMonitor positionMonitor;
    private final RiskManager     riskManager;
    private final TradeLogStore   tradeLogger;
    private final BrokerApiClient brokerApiClient;

    @Value("${executor.lot-size:0.01}")
    private double defaultLotSize;

    /** Toggled by CliCommandHandler before starting the candle stream */
    private volatile boolean liveMode = false;

    public void setLiveMode(boolean live) {
        this.liveMode = live;
        log.info("TradeExecutor mode → {}", live ? "LIVE (real broker orders)" : "PAPER SIMULATION");
    }

    public boolean isLiveMode() { return liveMode; }

    // ── Signal handler ────────────────────────────────────────────────────────

    /**
     * Called when the strategy emits an actionable signal.
     * Opens a position (real or simulated) and registers it for monitoring.
     */
    public void onSignal(Signal signal, String symbol, long candleTimestamp) {
        if (positionMonitor.hasOpenPosition()) {
            log.debug("Already in a position — skipping signal");
            return;
        }
        if (!riskManager.canOpenTrade()) {
            log.info("Risk limit reached — signal skipped");
            return;
        }

        String mode      = liveMode ? "LIVE" : "PAPER";
        String direction = signal.getType() == SignalType.BUY ? "LONG" : "SHORT";
        String session   = SessionFilter.sessionName(candleTimestamp);
        String regime    = signal.getRegime() != null ? signal.getRegime().toString() : "";

        // 1. Log entry to DB
        TradeRecord record = tradeLogger.logEntry(
                symbol, mode, direction,
                signal.getStrategyName(),
                signal.getEntry(), signal.getStopLoss(), signal.getTakeProfit(),
                signal.getRrRatio(),
                session, regime, signal.getReason(),
                candleTimestamp);

        // 2. Place real broker order if live
        Long brokerPositionId = null;
        if (liveMode) {
            brokerPositionId = placeBrokerOrder(symbol, direction, signal);
            if (brokerPositionId == null) {
                log.warn("Broker order failed — position will still be tracked as LIVE simulation");
            }
        }

        // 3. Register for local SL/TP monitoring
        positionMonitor.open(record.getId(), signal, brokerPositionId, symbol, candleTimestamp);
        riskManager.recordTradeOpened();

        log.info("[{}] {} {} @ {:.2f}  SL={:.2f}  TP={:.2f}  broker={}",
                mode, direction, symbol, signal.getEntry(),
                signal.getStopLoss(), signal.getTakeProfit(), brokerPositionId);
    }

    // ── Candle handler ────────────────────────────────────────────────────────

    /**
     * Called on every closed candle BEFORE evaluating for new signals.
     * Checks all open positions; closes any that hit SL or TP.
     *
     * @return list of positions that were closed (may be empty)
     */
    public List<PositionCloseEvent> onCandle(Candle candle) {
        List<PositionCloseEvent> events = positionMonitor.check(candle);

        for (PositionCloseEvent event : events) {
            // Close broker-side position if live and we have a broker id
            if (liveMode && event.getBrokerPositionId() != null) {
                try {
                    brokerApiClient.closePosition(event.getBrokerPositionId());
                } catch (Exception e) {
                    log.warn("Could not close broker position {} — it may have been closed server-side: {}",
                            event.getBrokerPositionId(), e.getMessage());
                }
            }

            // Update DB record with exit details
            tradeLogger.logExit(event.getDbTradeId(), event.getExitPrice(), candle.getTimestamp());
            riskManager.recordTradeClosed();
        }
        return events;
    }

    /**
     * Checks open positions for EMA-based exit.
     * Call this after onCandle() when using EMA200_BREAKOUT strategy.
     *
     * @param emaValue  current EMA200 value computed from the candle buffer
     * @return list of positions closed by EMA exit (may be empty)
     */
    public List<PositionCloseEvent> onEmaExit(Candle candle, double emaValue) {
        List<PositionCloseEvent> events = positionMonitor.checkEmaExit(candle, emaValue);

        for (PositionCloseEvent event : events) {
            if (liveMode && event.getBrokerPositionId() != null) {
                try {
                    brokerApiClient.closePosition(event.getBrokerPositionId());
                } catch (Exception e) {
                    log.warn("Could not close broker position {} on EMA exit: {}",
                            event.getBrokerPositionId(), e.getMessage());
                }
            }
            tradeLogger.logExit(event.getDbTradeId(), event.getExitPrice(), candle.getTimestamp());
            riskManager.recordTradeClosed();
        }
        return events;
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Long placeBrokerOrder(String symbol, String direction, Signal signal) {
        // Preserve .TV suffix — broker expects "XAUUSD.TV" not "XAUUSD"
        String instrument = symbol.contains(":") ? symbol.split(":")[1] : symbol;
        instrument = instrument.replace(".fx", "").toUpperCase();

        // Use signal entry as approximation for ask/bid (spread ±0.30 for gold)
        double ask = signal.getEntry() + 0.30;
        double bid = signal.getEntry();

        try {
            Long posId = brokerApiClient.placeOrder(instrument, direction, defaultLotSize, ask, bid);
            // Attach SL/TP to the filled position
            brokerApiClient.modifyPosition(posId, signal.getStopLoss(), signal.getTakeProfit());
            return posId;
        } catch (BrokerApiClient.BrokerApiException e) {
            log.error("Broker order placement failed: {}", e.getMessage(), e);
            return null;
        }
    }
}
