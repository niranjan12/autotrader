package com.trader.db.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.trader.db.entity.TradeRecord;
import com.trader.db.model.ModeYearMonth;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * File-based trade log — active when db.enabled=false (default).
 *
 * Stores trades as JSON Lines (one TradeRecord per line) at:
 *   ./logs/trade_log.jsonl
 *
 * Used during development / EC2 setup before RDS is configured.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "db.enabled", havingValue = "false", matchIfMissing = true)
public class FileTradeLogger implements TradeLogStore {

    private final Path         logFile;
    private final ObjectMapper mapper;
    private final AtomicLong   idSeq = new AtomicLong(1);

    public FileTradeLogger(
            @Value("${trading.log-file:./logs/trade_log.jsonl}") String logFilePath) {
        this.logFile = Path.of(logFilePath);
        this.mapper  = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        // Seed the ID sequence from existing file to avoid duplicates on restart
        try {
            List<TradeRecord> existing = readAll();
            existing.stream()
                    .filter(r -> r.getId() != null)
                    .mapToLong(TradeRecord::getId)
                    .max()
                    .ifPresent(max -> idSeq.set(max + 1));
            log.info("FileTradeLogger initialised — {} existing records, next id={}",
                    existing.size(), idSeq.get());
        } catch (Exception e) {
            log.debug("No existing trade log file — starting fresh");
        }
    }

    // ── Entry ─────────────────────────────────────────────────────────────────

    @Override
    public synchronized TradeRecord logEntry(
            String symbol, String mode, String direction, String strategy,
            double entryPrice, double stopLoss, double takeProfit, double rrRatio,
            String session, String regime, String reason, long signalEpoch) {

        LocalDateTime openTime = toUtc(signalEpoch);

        TradeRecord record = TradeRecord.builder()
                .id(idSeq.getAndIncrement())
                .tradeDate(openTime.toLocalDate())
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

        appendLine(record);
        log.info("Trade logged [FILE][{}] id={} {} {} @ {}  SL={}  TP={}",
                mode, record.getId(), direction, symbol, entryPrice, stopLoss, takeProfit);
        return record;
    }

    // ── Exit ──────────────────────────────────────────────────────────────────

    @Override
    public synchronized void logExit(Long tradeId, double exitPrice, long closeEpoch) {
        List<TradeRecord> all = readAll();

        boolean found = false;
        for (TradeRecord r : all) {
            if (tradeId.equals(r.getId())) {
                double pnlPoints = "LONG".equals(r.getDirection())
                        ? exitPrice - r.getEntryPrice()
                        : r.getEntryPrice() - exitPrice;

                r.setCloseTime(toUtc(closeEpoch));
                r.setExitPrice(exitPrice);
                r.setPnlPoints(pnlPoints);
                r.setPnlUsd(pnlPoints);
                r.setOutcome(pnlPoints > 0 ? "WIN" : pnlPoints < 0 ? "LOSS" : "BREAKEVEN");
                found = true;

                log.info("Trade closed [FILE] id={} outcome={} pnl={}pts",
                        tradeId, r.getOutcome(), String.format("%+.2f", pnlPoints));
                break;
            }
        }

        if (!found) {
            log.warn("logExit: trade id={} not found in file", tradeId);
            return;
        }

        rewriteAll(all);
    }

    // ── Queries ───────────────────────────────────────────────────────────────

    @Override
    public List<TradeRecord> findAll() {
        return readAll();
    }

    @Override
    public List<TradeRecord> findOpenTrades() {
        return readAll().stream()
                .filter(r -> "OPEN".equals(r.getOutcome()))
                .collect(Collectors.toList());
    }

    @Override
    public List<TradeRecord> findByMode(String mode) {
        String upper = mode.toUpperCase();
        return readAll().stream()
                .filter(r -> upper.equals(r.getMode()))
                .collect(Collectors.toList());
    }

    @Override
    public List<TradeRecord> findByModeYearMonth(String mode, int year, int month) {
        String upper = mode.toUpperCase();
        return readAll().stream()
                .filter(r -> upper.equals(r.getMode())
                        && r.getTradeDate() != null
                        && r.getTradeDate().getYear()        == year
                        && r.getTradeDate().getMonthValue()  == month)
                .collect(Collectors.toList());
    }

    @Override
    public List<ModeYearMonth> findDistinctModeYearMonths() {
        return readAll().stream()
                .filter(r -> r.getTradeDate() != null)
                .map(r -> new ModeYearMonth(r.getMode(),
                        r.getTradeDate().getYear(),
                        r.getTradeDate().getMonthValue()))
                .distinct()
                .sorted(Comparator.comparingInt(ModeYearMonth::getYr)
                        .thenComparingInt(ModeYearMonth::getMo)
                        .thenComparing(ModeYearMonth::getMode))
                .collect(Collectors.toList());
    }

    // ── File I/O ──────────────────────────────────────────────────────────────

    private void appendLine(TradeRecord record) {
        try {
            Files.createDirectories(logFile.getParent() == null ? Path.of(".") : logFile.getParent());
            String line = mapper.writeValueAsString(record) + System.lineSeparator();
            Files.writeString(logFile, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.error("Failed to append trade to log file: {}", e.getMessage(), e);
        }
    }

    private List<TradeRecord> readAll() {
        if (!Files.exists(logFile)) return new ArrayList<>();
        try {
            List<TradeRecord> records = new ArrayList<>();
            for (String line : Files.readAllLines(logFile)) {
                line = line.trim();
                if (!line.isEmpty()) {
                    records.add(mapper.readValue(line, TradeRecord.class));
                }
            }
            return records;
        } catch (IOException e) {
            log.error("Failed to read trade log file: {}", e.getMessage(), e);
            return new ArrayList<>();
        }
    }

    private void rewriteAll(List<TradeRecord> records) {
        try {
            List<String> lines = new ArrayList<>();
            for (TradeRecord r : records) {
                lines.add(mapper.writeValueAsString(r));
            }
            Files.createDirectories(logFile.getParent() == null ? Path.of(".") : logFile.getParent());
            Files.write(logFile, lines, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            log.error("Failed to rewrite trade log file: {}", e.getMessage(), e);
        }
    }

    private LocalDateTime toUtc(long epochSeconds) {
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneOffset.UTC);
    }
}
