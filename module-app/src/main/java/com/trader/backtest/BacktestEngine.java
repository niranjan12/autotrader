package com.trader.backtest;

import com.trader.candle.model.Candle;
import com.trader.candle.model.Timeframe;
import com.trader.candle.service.CandleService;
import com.trader.db.service.TradeLogStore;
import com.trader.db.entity.TradeRecord;
import com.trader.strategy.StrategyEngine;
import com.trader.strategy.signal.Signal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import org.springframework.beans.factory.annotation.Value;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs a historical backtest on STEMA+200MA strategy.
 *
 * Algorithm:
 *   1. Fetch (candleCount + WARMUP) historical 3m candles
 *   2. Use first WARMUP bars to seed the indicator buffer
 *   3. For each subsequent candle:
 *      a. Check open position for SL/TP hit
 *      b. Evaluate strategy signal
 *      c. If actionable and no open position → open simulated trade
 *   4. Force-close any remaining position at last candle
 *   5. Return aggregated BacktestResult
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BacktestEngine {

    private static final int BUFFER_SIZE = 300;

    private final CandleService   candleService;
    private final StrategyEngine  strategyEngine;
    private final TradeLogStore   tradeLogger;

    @Value("${backtest.cooldown-minutes:30}")
    private int cooldownMinutes;

    @Value("${executor.max-trades-per-day:4}")
    private int maxTradesPerDay;

    @Value("${trading.setup:TRIPLE_EMA_ATR}")
    private String configSetup;

    private static int warmupFor(String setup) {
        return switch (setup) {
            case "TRIPLE_EMA_ATR"  -> 210;
            case "EMA200_BREAKOUT" -> 205;
            default                -> 50;
        };
    }

    // ── Run ───────────────────────────────────────────────────────────────────

    /**
     * Executes the backtest.
     *
     * @param symbol      TradingView symbol (e.g. "VANTAGE:XAUUSD.tv")
     * @param candleCount number of bars to test (excluding warmup)
     * @return aggregated BacktestResult
     */
    public BacktestResult run(String symbol, int candleCount, Timeframe timeframe) {
        int warmup     = warmupFor(configSetup);
        int totalFetch = candleCount + warmup;
        log.info("Backtest starting: setup={} {} bars requested, fetching {} (incl. {} warmup)",
                configSetup, candleCount, totalFetch, warmup);

        List<Candle> allCandles = candleService.getHistorical(symbol, timeframe, totalFetch);

        if (allCandles.size() < warmup + 1) {
            log.warn("Insufficient candles for backtest: got {}, need at least {}", allCandles.size(), warmup + 1);
            return BacktestResult.compute(List.of());
        }

        ArrayDeque<Candle>         buffer    = new ArrayDeque<>(BUFFER_SIZE);
        BacktestPositionSimulator  simulator = new BacktestPositionSimulator();
        List<BacktestTrade>        trades    = new ArrayList<>();

        long cooldownSeconds = cooldownMinutes * 60L;
        long lastTradeEpoch  = 0;
        int  dailyCount      = 0;
        int  lastTradeDay    = -1;

        // Seed warmup buffer — no signals generated here
        for (int i = 0; i < warmup && i < allCandles.size(); i++) {
            buffer.addLast(allCandles.get(i));
        }

        // Iterate test bars
        int tested = 0;
        for (int i = warmup; i < allCandles.size(); i++) {
            Candle candle = allCandles.get(i);

            // 1. Check open position against this candle (SL/TP)
            if (simulator.hasOpenPosition()) {
                simulator.check(candle).ifPresent(trades::add);
            }

            // 1b. EMA200_BREAKOUT: also check EMA-based exit
            if (simulator.hasOpenPosition() && "EMA200_BREAKOUT".equals(configSetup)) {
                double ema200 = strategyEngine.currentEma200(new ArrayList<>(buffer));
                if (!Double.isNaN(ema200)) {
                    simulator.checkEmaExit(candle, ema200).ifPresent(trades::add);
                }
            }

            // 2. Update rolling buffer
            buffer.addLast(candle);
            if (buffer.size() > BUFFER_SIZE) buffer.pollFirst();

            // 3. Evaluate strategy
            Signal signal = strategyEngine.evaluateSetup(configSetup, new ArrayList<>(buffer));

            // 4. Open trade on actionable signal if no position open + guards pass
            if (signal.isActionable() && !simulator.hasOpenPosition()) {

                // Reset daily counter at start of new UTC day
                int today = Instant.ofEpochSecond(candle.getTimestamp())
                        .atZone(ZoneOffset.UTC).getDayOfYear();
                if (today != lastTradeDay) {
                    dailyCount   = 0;
                    lastTradeDay = today;
                }

                // Daily limit guard
                if (dailyCount >= maxTradesPerDay) {
                    log.debug("Daily limit reached ({}) — skipping signal", maxTradesPerDay);
                    tested++;
                    continue;
                }

                // Cooldown guard
                if (lastTradeEpoch > 0 && candle.getTimestamp() - lastTradeEpoch < cooldownSeconds) {
                    log.debug("Cooldown active — {}min remaining, skipping signal",
                            (cooldownSeconds - (candle.getTimestamp() - lastTradeEpoch)) / 60);
                    tested++;
                    continue;
                }

                simulator.open(signal);
                lastTradeEpoch = candle.getTimestamp();
                dailyCount++;
                log.debug("Backtest trade opened: {} {} @ {} (daily={}/{})",
                        signal.getType(), symbol, signal.getEntry(), dailyCount, maxTradesPerDay);
            }

            tested++;
        }

        // 5. Close any still-open position at last candle's close
        if (simulator.hasOpenPosition() && !allCandles.isEmpty()) {
            trades.add(simulator.closeAtMarket(allCandles.get(allCandles.size() - 1)));
        }

        log.info("Backtest complete: {} bars tested, {} trades generated", tested, trades.size());
        return BacktestResult.compute(trades);
    }

    // ── DB Logging ────────────────────────────────────────────────────────────

    /**
     * Persists all backtest trades to the trade_log table with mode="BACKTEST".
     * This allows ExcelReportWriter to include them in the trade journal.
     */
    public void logToDb(BacktestResult result, String symbol) {
        for (BacktestTrade trade : result.getTrades()) {
            TradeRecord record = tradeLogger.logEntry(
                    symbol,
                    "BACKTEST",
                    trade.getDirection(),
                    trade.getStrategyName() != null ? trade.getStrategyName() : "STEMA_200MA",
                    trade.getEntry(),
                    trade.getStopLoss(),
                    trade.getTakeProfit(),
                    trade.getTakeProfit() > 0 && trade.getStopLoss() > 0
                            ? Math.abs(trade.getTakeProfit() - trade.getEntry())
                              / Math.abs(trade.getEntry() - trade.getStopLoss())
                            : 2.0,
                    trade.getSession(),
                    trade.getRegime(),
                    trade.getReason(),
                    trade.getEntryEpoch());

            tradeLogger.logExit(record.getId(), trade.getExitPrice(), trade.getExitEpoch());
        }
        log.info("Logged {} backtest trades to DB", result.getTrades().size());
    }
}
