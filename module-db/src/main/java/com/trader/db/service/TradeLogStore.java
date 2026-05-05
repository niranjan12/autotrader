package com.trader.db.service;

import com.trader.db.entity.TradeRecord;
import com.trader.db.model.ModeYearMonth;

import java.util.List;

/**
 * Abstraction over trade persistence.
 *
 * Two implementations:
 *   - {@link TradeLogger}     — MySQL via Spring Data JDBC  (db.enabled=true)
 *   - {@link FileTradeLogger} — local JSONL file            (db.enabled=false, default)
 */
public interface TradeLogStore {

    TradeRecord logEntry(
            String symbol, String mode, String direction, String strategy,
            double entryPrice, double stopLoss, double takeProfit, double rrRatio,
            String session, String regime, String reason, long signalEpoch);

    void logExit(Long tradeId, double exitPrice, long closeEpoch);

    List<TradeRecord> findAll();

    List<TradeRecord> findOpenTrades();

    List<TradeRecord> findByMode(String mode);

    List<TradeRecord> findByModeYearMonth(String mode, int year, int month);

    List<ModeYearMonth> findDistinctModeYearMonths();
}
