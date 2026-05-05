package com.trader.db.service;

import com.trader.db.entity.TradeRecord;
import com.trader.db.model.ModeYearMonth;
import com.trader.db.repository.TradeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * DB-backed trade logger — active when db.enabled=true.
 * Records trades and updates their outcomes in MySQL via Spring Data JDBC.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "db.enabled", havingValue = "true")
public class TradeLogger implements TradeLogStore {

    private final TradeRepository repo;

    // ── Entry ─────────────────────────────────────────────────────────────────

    /**
     * Logs a new trade entry.  Outcome is set to OPEN until logExit() is called.
     *
     * @param symbol        e.g. "VANTAGE:XAUUSD.tv"
     * @param mode          "PAPER" or "LIVE"
     * @param direction     "LONG" or "SHORT"
     * @param strategy      strategy name
     * @param entryPrice    signal entry price
     * @param stopLoss      stop loss level
     * @param takeProfit    take profit level
     * @param rrRatio       risk:reward ratio
     * @param session       "London", "New York", etc.
     * @param regime        market regime description
     * @param reason        human-readable signal rationale
     * @param signalEpoch   signal candle close timestamp (epoch seconds UTC)
     * @return saved TradeRecord with generated id
     */
    public TradeRecord logEntry(
            String symbol,
            String mode,
            String direction,
            String strategy,
            double entryPrice,
            double stopLoss,
            double takeProfit,
            double rrRatio,
            String session,
            String regime,
            String reason,
            long   signalEpoch) {

        LocalDateTime openTime = toUtc(signalEpoch);
        LocalDate     tradeDate = openTime.toLocalDate();

        TradeRecord record = TradeRecord.builder()
                .tradeDate(tradeDate)
                .openTime(openTime)
                .symbol(symbol)
                .mode(mode.toUpperCase())
                .direction(direction.toUpperCase())
                .strategy(strategy)
                .entryPrice(entryPrice)
                .stopLoss(stopLoss)
                .takeProfit(takeProfit)
                .rrRatio(rrRatio)
                .exitPrice(0)
                .pnlPoints(0)
                .pnlUsd(0)
                .outcome("OPEN")
                .session(session)
                .regime(regime)
                .reason(reason)
                .notes("")
                .createdAt(LocalDateTime.now(ZoneOffset.UTC))
                .build();

        TradeRecord saved = repo.save(record);
        log.info("Trade logged [{}] id={} {} {} @ {}  SL={}  TP={}",
                mode, saved.getId(), direction, symbol, entryPrice, stopLoss, takeProfit);
        return saved;
    }

    // ── Exit ──────────────────────────────────────────────────────────────────

    /**
     * Updates a trade when it closes.
     * Calculates P&L and determines outcome (WIN / LOSS / BREAKEVEN).
     *
     * @param tradeId        id returned by logEntry()
     * @param exitPrice      actual exit price
     * @param closeEpoch     close timestamp (epoch seconds UTC)
     */
    public void logExit(Long tradeId, double exitPrice, long closeEpoch) {
        TradeRecord record = repo.findById(tradeId)
                .orElseThrow(() -> new IllegalArgumentException("Trade not found: " + tradeId));

        double pnlPoints = "LONG".equals(record.getDirection())
                ? exitPrice - record.getEntryPrice()
                : record.getEntryPrice() - exitPrice;

        String outcome;
        if      (pnlPoints > 0)  outcome = "WIN";
        else if (pnlPoints < 0)  outcome = "LOSS";
        else                     outcome = "BREAKEVEN";

        repo.updateExit(tradeId, toUtc(closeEpoch), exitPrice, pnlPoints, pnlPoints, outcome);

        log.info("Trade closed id={} outcome={} pnl={}pts", tradeId, outcome, String.format("%+.2f", pnlPoints));
    }

    // ── Queries ───────────────────────────────────────────────────────────────

    public List<TradeRecord> findAll()            { return repo.findAllOrdered(); }
    public List<TradeRecord> findOpenTrades()      { return repo.findOpenTrades(); }
    public List<TradeRecord> findByMode(String m)  { return repo.findByMode(m.toUpperCase()); }

    public List<TradeRecord> findByModeYearMonth(String mode, int year, int month) {
        return repo.findByModeYearMonth(mode.toUpperCase(), year, month);
    }

    public List<ModeYearMonth> findDistinctModeYearMonths() {
        return repo.findAllOrdered().stream()
                .map(t -> new ModeYearMonth(
                        t.getMode(),
                        t.getTradeDate().getYear(),
                        t.getTradeDate().getMonthValue()))
                .distinct()
                .sorted(Comparator.comparingInt(ModeYearMonth::getYr)
                        .thenComparingInt(ModeYearMonth::getMo)
                        .thenComparing(ModeYearMonth::getMode))
                .collect(Collectors.toList());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private LocalDateTime toUtc(long epochSeconds) {
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneOffset.UTC);
    }
}
