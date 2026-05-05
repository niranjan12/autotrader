package com.trader.cli;

import com.trader.auth.AuthContext;
import com.trader.backtest.BacktestEngine;
import com.trader.backtest.BacktestResult;
import com.trader.backtest.BacktestTrade;
import com.trader.candle.model.Candle;
import com.trader.candle.model.Timeframe;
import com.trader.candle.service.CandleService;
import com.trader.db.report.ExcelReportWriter;
import com.trader.db.service.TradeLogStore;
import com.trader.executor.broker.BrokerApiClient;
import com.trader.executor.model.PositionCloseEvent;
import com.trader.executor.service.TradeExecutor;
import com.trader.strategy.StrategyEngine;
import com.trader.strategy.filter.SessionFilter;
import com.trader.strategy.regime.RegimeResult;
import com.trader.strategy.signal.Signal;
import com.trader.strategy.signal.SignalType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Handles CLI --mode=xxx routing.
 *
 * Modes:
 *   auth-check   Validate credentials and exit
 *   candles      Fetch and print candles, then exit
 *   paper        Paper trading — streams 3m candles, logs signals to DB
 *   live         Live auto-trading — TODO Module 4 (Executor)
 *   backtest     Historical backtest — TODO
 *   report       Generate Excel trade journal on demand
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CliCommandHandler {

    private final AuthContext       authContext;
    private final CandleService     candleService;
    private final StrategyEngine    strategyEngine;
    private final TradeLogStore     tradeLogger;
    private final ExcelReportWriter reportWriter;
    private final TradeExecutor     tradeExecutor;
    private final BacktestEngine    backtestEngine;
    private final BrokerApiClient   brokerApiClient;

    @Value("${backtest.cooldown-minutes:30}")
    private int cooldownMinutes;

    @Value("${trading.symbols}")
    private List<String> configSymbols;

    @Value("${trading.timeframe:3}")
    private String configTimeframe;

    @Value("${trading.setup:TRIPLE_EMA_ATR}")
    private String configSetup;

    public void handle(String mode, ApplicationArguments args) throws Exception {
        switch (mode.toLowerCase()) {
            case "auth-check" -> runAuthCheck();
            case "candles"    -> runCandles(args);
            case "paper"      -> runPaper(args);
            case "live"       -> runLive(args);
            case "backtest"   -> runBacktest(args);
            case "report"     -> runReport(args);
            case "trade"      -> runTrade(args);
            default           -> printHelp();
        }
    }

    // ── auth-check ────────────────────────────────────────────────────────────

    private void runAuthCheck() {
        System.out.println("Account ID : " + authContext.getBrokerAccountId());
        System.out.println("Broker URL : " + authContext.getBrokerBaseUrl());
        System.out.println();
        System.out.println("Run with --mode=paper to start paper trading.");
        System.exit(0);
    }

    // ── candles ───────────────────────────────────────────────────────────────

    private void runCandles(ApplicationArguments args) {
        String tf    = getArg(args, "timeframe", "5");
        int    count = Integer.parseInt(getArg(args, "count", "100"));
        String sym   = getArg(args, "symbol", "VANTAGE:XAUUSD.tv");

        System.out.printf("Fetching %d candles for %s [%s]...%n", count, sym, tf);

        var candles = candleService.getHistorical(sym, Timeframe.from(tf), count);

        if (candles.isEmpty()) {
            System.out.println("No candles returned.");
        } else {
            System.out.printf("%-20s  %8s  %8s  %8s  %8s  %10s%n",
                    "Time (UTC)", "Open", "High", "Low", "Close", "Volume");
            System.out.println("-".repeat(70));
            candles.forEach(c -> System.out.printf("%-20s  %8.2f  %8.2f  %8.2f  %8.2f  %10.0f%n",
                    c.getDateTimeUtc(), c.getOpen(), c.getHigh(), c.getLow(), c.getClose(), c.getVolume()));
        }
        System.exit(0);
    }

    // ── paper ─────────────────────────────────────────────────────────────────

    private static final DateTimeFormatter UTC_FMT =
            DateTimeFormatter.ofPattern("HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private void runPaper(ApplicationArguments args) {
        List<String> syms            = getSymbolList(args);
        Timeframe    tf              = Timeframe.from(getArg(args, "timeframe", configTimeframe));
        long         cooldownSeconds = cooldownMinutes * 60L;
        int          minWarmup       = warmupFor(configSetup);

        System.out.println("╔══════════════════════════════════════════════════════╗");
        System.out.printf ("║  %-52s║%n", " Setup: " + configSetup + "  —  PAPER TRADING");
        System.out.println("╚══════════════════════════════════════════════════════╝");
        System.out.printf("  Symbols  : %s%n", syms);
        System.out.printf("  Timeframe: %s%n", tf.label);
        System.out.println("  Signals logged to DB  |  Report auto-generated 18:00 UTC");
        System.out.println("  Press Ctrl+C to stop");
        System.out.println();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\nShutting down streams...");
            candleService.stopAllStreams();
        }));

        for (String sym : syms) {
            ArrayDeque<Candle> buffer         = new ArrayDeque<>(300);
            AtomicLong         lastTradeEpoch = new AtomicLong(0);
            AtomicLong         lastHourKey    = new AtomicLong(-1);

            candleService.streamLive(sym, tf, 250, candle -> {
                if (candle.isLive()) return;

                buffer.addLast(candle);
                if (buffer.size() > 300) buffer.pollFirst();

                String time = UTC_FMT.format(Instant.ofEpochSecond(candle.getTimestamp()));

                if (buffer.size() < minWarmup) {
                    System.out.printf("[%s][%s] Warming up... %d/%d candles%n",
                            time, sym, buffer.size(), minWarmup);
                    return;
                }

                Signal signal = strategyEngine.evaluateSetup(configSetup, new ArrayList<>(buffer));
                printSignal(signal, candle, time, sym);

                // Hourly summary
                long hourKey = candle.getTimestamp() / 3600;
                if (lastHourKey.getAndSet(hourKey) != hourKey) {
                    List<Candle> candles1h = candleService.getHistorical(sym, Timeframe.H1, 20);
                    RegimeResult regime    = strategyEngine.detectRegime(candles1h);
                    printHourlySummary(candle, time, sym, configSetup, signal, regime);
                }

                long last = lastTradeEpoch.get();
                if (signal.isActionable() && last > 0
                        && candle.getTimestamp() - last < cooldownSeconds) {
                    System.out.printf("  COOLDOWN — %d min remaining%n",
                            (cooldownSeconds - (candle.getTimestamp() - last)) / 60);
                    return;
                }

                if (signal.isActionable()) {
                    lastTradeEpoch.set(candle.getTimestamp());
                    String direction = signal.getType() == SignalType.BUY ? "LONG" : "SHORT";
                    tradeLogger.logEntry(
                            sym, "PAPER", direction,
                            signal.getStrategyName(),
                            signal.getEntry(), signal.getStopLoss(), signal.getTakeProfit(),
                            signal.getRrRatio(),
                            SessionFilter.sessionName(signal.getTimestamp()),
                            signal.getRegime() != null ? signal.getRegime().toString() : "",
                            signal.getReason(),
                            signal.getTimestamp());
                }
            });
        }

        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void printSignal(Signal signal, Candle candle, String time, String sym) {
        System.out.printf("%n[%s][%s] candle closed | Close: %.2f%n", time, sym, candle.getClose());

        if (!signal.isActionable()) {
            System.out.printf("  WAIT  — %s%n", signal.getReason());
            return;
        }

        String arrow = signal.getType() == SignalType.BUY ? "LONG " : "SHORT";
        String badge = signal.getType() == SignalType.BUY ? "✅" : "🔻";
        System.out.println("  " + signal.getReason());
        System.out.println("  ─────────────────────────────────────────────────");
        System.out.printf("  %s %s  Entry: %.2f  SL: %.2f  TP: %.2f  RR 1:%.0f  [logged to DB]%n",
                badge, arrow,
                signal.getEntry(), signal.getStopLoss(), signal.getTakeProfit(), signal.getRrRatio());
        System.out.println();
    }

    // ── report ────────────────────────────────────────────────────────────────

    private void runReport(ApplicationArguments args) {
        System.out.println("Generating trade journal...");
        reportWriter.generateReport();
        System.exit(0);
    }

    // ── live ──────────────────────────────────────────────────────────────────

    private void runLive(ApplicationArguments args) {
        List<String> syms              = getSymbolList(args);
        Timeframe    tf                = Timeframe.from(getArg(args, "timeframe", configTimeframe));
        boolean      liveTrading       = Boolean.parseBoolean(getArg(args, "live", "false"));
        long         cooldownSecondsLive = cooldownMinutes * 60L;
        int          minWarmup         = warmupFor(configSetup);

        tradeExecutor.setLiveMode(liveTrading);

        System.out.println("╔══════════════════════════════════════════════════════╗");
        if (liveTrading) {
            System.out.printf("║  %-52s║%n", " Setup: " + configSetup + "  —  LIVE (REAL MONEY)");
        } else {
            System.out.printf("║  %-52s║%n", " Setup: " + configSetup + "  —  EXECUTOR SIMULATION");
        }
        System.out.println("╚══════════════════════════════════════════════════════╝");
        System.out.printf("  Symbols   : %s%n", syms);
        System.out.printf("  Timeframe : %s%n", tf.label);
        System.out.printf("  Mode      : %s%n", liveTrading ? "LIVE — real broker orders" : "PAPER — simulated (SL/TP tracked locally)");
        System.out.println("  Press Ctrl+C to stop");
        System.out.println();

        if (liveTrading) {
            System.out.println("  !! LIVE TRADING ACTIVE — REAL ORDERS WILL BE PLACED !!");
            System.out.println();
        }

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\nShutting down streams...");
            candleService.stopAllStreams();
        }));

        for (String sym : syms) {
            ArrayDeque<Candle> buffer             = new ArrayDeque<>(300);
            AtomicLong         lastTradeEpochLive = new AtomicLong(0);
            AtomicLong         lastHourKey        = new AtomicLong(-1);
            AtomicLong         lastHeartbeatEpoch = new AtomicLong(0);

            candleService.streamLive(sym, tf, 250, candle -> {
                if (candle.isLive()) return;

                buffer.addLast(candle);
                if (buffer.size() > 300) buffer.pollFirst();

                String time = UTC_FMT.format(Instant.ofEpochSecond(candle.getTimestamp()));

                if (buffer.size() < minWarmup) {
                    System.out.printf("[%s][%s] Warming up... %d/%d candles%n",
                            time, sym, buffer.size(), minWarmup);
                    return;
                }

                // Heartbeat every 5 minutes
                long now = candle.getTimestamp();
                if (now - lastHeartbeatEpoch.get() >= 300) {
                    lastHeartbeatEpoch.set(now);
                    double ema200 = strategyEngine.currentEma200(new ArrayList<>(buffer));
                    String ema200Str = Double.isNaN(ema200) ? "n/a" : String.format("%.2f", ema200);
                    log.info("[HEARTBEAT][{}] price={} | EMA200={}", sym, String.format("%.2f", candle.getClose()), ema200Str);
                }

                // 1. Check open positions against this candle (SL/TP)
                List<PositionCloseEvent> exits = tradeExecutor.onCandle(candle);
                exits.forEach(e -> printClose(e, time, liveTrading));

                // 1b. EMA200_BREAKOUT: also exit if price closes back through EMA200
                if ("EMA200_BREAKOUT".equals(configSetup)) {
                    double ema200 = strategyEngine.currentEma200(new ArrayList<>(buffer));
                    if (!Double.isNaN(ema200)) {
                        List<PositionCloseEvent> emaExits = tradeExecutor.onEmaExit(candle, ema200);
                        emaExits.forEach(e -> printClose(e, time, liveTrading));
                    }
                }

                // 2. Evaluate strategy for new signal
                Signal signal = strategyEngine.evaluateSetup(configSetup, new ArrayList<>(buffer));
                System.out.printf("%n[%s][%s] candle closed | Close: %.2f%n", time, sym, candle.getClose());

                // Hourly summary (before printing signal to keep output grouped)
                long hourKey = candle.getTimestamp() / 3600;
                if (lastHourKey.getAndSet(hourKey) != hourKey) {
                    List<Candle> candles1h = candleService.getHistorical(sym, Timeframe.H1, 20);
                    RegimeResult regime    = strategyEngine.detectRegime(candles1h);
                    printHourlySummary(candle, time, sym, configSetup, signal, regime);
                }

                if (!signal.isActionable()) {
                    System.out.printf("  WAIT  — %s%n", signal.getReason());
                    return;
                }

                long lastLive = lastTradeEpochLive.get();
                if (lastLive > 0 && candle.getTimestamp() - lastLive < cooldownSecondsLive) {
                    System.out.printf("  COOLDOWN — %d min remaining%n",
                            (cooldownSecondsLive - (candle.getTimestamp() - lastLive)) / 60);
                    return;
                }

                lastTradeEpochLive.set(candle.getTimestamp());
                printLiveSignal(signal, candle, time, liveTrading, sym);
                tradeExecutor.onSignal(signal, sym, candle.getTimestamp());
            });
        }

        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void printLiveSignal(Signal signal, Candle candle, String time, boolean live, String sym) {
        String arrow = signal.getType() == SignalType.BUY ? "LONG " : "SHORT";
        String badge = signal.getType() == SignalType.BUY ? "✅" : "🔻";
        String tag   = live ? "[LIVE]" : "[SIM]";
        System.out.printf("%n[%s][%s] candle closed | Close: %.2f%n", time, sym, candle.getClose());
        System.out.println("  " + signal.getReason());
        System.out.println("  ─────────────────────────────────────────────────");
        System.out.printf("  %s %s %s  Entry: %.2f  SL: %.2f  TP: %.2f  RR 1:%.0f%n",
                badge, tag, arrow,
                signal.getEntry(), signal.getStopLoss(), signal.getTakeProfit(), signal.getRrRatio());
        System.out.println();
    }

    private void printClose(PositionCloseEvent event, String time, boolean live) {
        String tag     = live ? "[LIVE]" : "[SIM]";
        String outcome = event.outcome();
        String icon    = "WIN".equals(outcome) ? "✅" : "❌";
        String reason  = event.getReason().toString();
        System.out.printf("%n[%s] %s Position CLOSED %s %s @ %.2f  (%s)%n",
                time, tag, icon, event.getDirection(), event.getExitPrice(), reason);
        System.out.println();
    }

    // ── backtest ──────────────────────────────────────────────────────────────

    private void runBacktest(ApplicationArguments args) {
        int          count = Integer.parseInt(getArg(args, "count", "1500"));
        Timeframe    tf    = Timeframe.from(getArg(args, "timeframe", configTimeframe));
        List<String> syms  = getSymbolList(args);

        boolean anyTrades = false;
        for (String sym : syms) {
            System.out.printf("Running backtest — %d x %s bars on %s%n", count, tf.label, sym);
            System.out.println("Fetching historical candles from TradingView...");
            System.out.println();

            BacktestResult result = backtestEngine.run(sym, count, tf);
            printBacktestSummary(result, count, sym, tf);

            if (!result.getTrades().isEmpty()) {
                backtestEngine.logToDb(result, sym);
                System.out.println("Trades logged to DB (mode=BACKTEST).");
                anyTrades = true;
            }
            System.out.println();
        }

        if (anyTrades) {
            reportWriter.generateReport();
            System.out.println("Excel report updated: ./reports/trade_journal.xlsx");
        }

        System.exit(0);
    }

    private void printBacktestSummary(BacktestResult r, int requestedBars, String sym, Timeframe tf) {
        String header = String.format("BACKTEST — %s  %s  (%d bars)", sym, tf.label, requestedBars);
        int    width  = Math.max(header.length() + 4, 58);
        String bar    = "═".repeat(width - 2);

        System.out.println("╔" + bar + "╗");
        System.out.printf("║  %-" + (width - 4) + "s  ║%n", header);
        System.out.println("╠" + bar + "╣");

        if (r.getTotalTrades() == 0) {
            System.out.printf("║  %-" + (width - 4) + "s  ║%n", "No signals generated in this period.");
            System.out.println("╚" + bar + "╝");
            return;
        }

        System.out.printf("║  Trades     : %-6d   Wins  : %-6d   Losses : %-4d  ║%n",
                r.getTotalTrades(), r.getWins(), r.getLosses());
        System.out.printf("║  Win rate   : %5.1f%%   Profit factor : %-6.2f            ║%n",
                r.getWinRate(), r.getProfitFactor() == Double.MAX_VALUE ? 999.0 : r.getProfitFactor());
        System.out.printf("║  Total P&L  : %+.1f pts   Max Drawdown : %.1f pts         ║%n",
                r.getTotalPnlPoints(), r.getMaxDrawdownPoints());
        System.out.println("╠" + bar + "╣");
        System.out.printf("║  %-" + (width - 4) + "s  ║%n", "Trade Detail");
        System.out.println("╠" + bar + "╣");
        System.out.printf("║  %-17s %-5s %-8s %-8s %-8s %-6s %-9s ║%n",
                "Time (UTC)", "Dir", "Entry", "SL", "Exit", "P&L", "Outcome");
        System.out.println("╠" + bar + "╣");

        for (BacktestTrade t : r.getTrades()) {
            String time = java.time.Instant.ofEpochSecond(t.getEntryEpoch())
                    .atZone(java.time.ZoneOffset.UTC)
                    .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"));
            String icon = "WIN".equals(t.getOutcome()) ? "✅" : "LOSS".equals(t.getOutcome()) ? "❌" : "➖";
            System.out.printf("║  %-17s %-5s %-8.2f %-8.2f %-8.2f %+6.1f %-2s %-6s ║%n",
                    time, t.getDirection(), t.getEntry(), t.getStopLoss(), t.getExitPrice(),
                    t.getPnlPoints(), icon, t.getOutcome());
        }

        System.out.println("╚" + bar + "╝");
    }

    // ── Hourly summary ────────────────────────────────────────────────────────

    private void printHourlySummary(Candle candle, String time, String sym,
                                    String setup, Signal signal, RegimeResult regime) {
        String session   = SessionFilter.sessionName(candle.getTimestamp());
        String statusTag = signal.isActionable()
                ? signal.getType() + " @ " + String.format("%.2f", signal.getEntry())
                : "WAIT";
        String reason    = signal.getReason() != null ? signal.getReason() : "";
        if (reason.length() > 55) reason = reason.substring(0, 52) + "...";

        String moodLabel  = regime.getRegime().label;
        String moodReason = regime.getReason() != null ? regime.getReason() : "";
        if (moodReason.length() > 43) moodReason = moodReason.substring(0, 40) + "...";

        System.out.println();
        System.out.println("  ┌─ HOURLY SUMMARY ─────────────────────────────────────┐");
        System.out.printf ("  │  Time    : %-43s│%n", time);
        System.out.printf ("  │  Symbol  : %-43s│%n", sym);
        System.out.printf ("  │  Setup   : %-43s│%n", setup);
        System.out.printf ("  │  Price   : %-43s│%n", String.format("%.2f", candle.getClose()));
        System.out.printf ("  │  Session : %-43s│%n", session);
        System.out.println("  ├─ MARKET MOOD (1h) ───────────────────────────────────┤");
        System.out.printf ("  │  Regime  : %-43s│%n", moodLabel);
        System.out.printf ("  │  Why     : %-43s│%n", moodReason);
        System.out.println("  ├──────────────────────────────────────────────────────┤");
        System.out.printf ("  │  Status  : %-43s│%n", statusTag);
        System.out.printf ("  │  Reason  : %-43s│%n", reason);
        System.out.println("  └──────────────────────────────────────────────────────┘");
        System.out.println();
    }

    // ── Setup helpers ─────────────────────────────────────────────────────────

    /**
     * Minimum candle count before signal evaluation begins.
     * TRIPLE_EMA_ATR needs 210 candles for EMA(200) to stabilise.
     * PDHL and ORB only need enough history for their level calculations.
     */
    private static int warmupFor(String setup) {
        return switch (setup) {
            case "TRIPLE_EMA_ATR"   -> 210;
            case "EMA200_BREAKOUT"  -> 205;
            default                 -> 50;
        };
    }

    // ── trade (manual) ────────────────────────────────────────────────────────

    /**
     * Manual trade CLI for testing live broker connectivity.
     *
     * Actions:
     *   buy        Place a LONG market order   --sl=<price> [--lots=0.01] [--symbol=...]
     *   sell       Place a SHORT market order  --sl=<price> [--lots=0.01] [--symbol=...]
     *   close      Close a position by ID      --position-id=<id>
     *   positions  List all open positions from broker
     */
    private void runTrade(ApplicationArguments args) {
        String action = getArg(args, "action", "").toLowerCase();
        String sym    = getArg(args, "symbol", configSymbols.isEmpty() ? "XAUUSD" : configSymbols.get(0));
        String instrument = sym.contains(":") ? sym.split(":")[1] : sym;
        instrument = instrument.replace(".fx", "").toUpperCase();

        switch (action) {

            case "buy", "sell" -> {
                String slStr   = getArg(args, "sl", "");
                String lotsStr = getArg(args, "lots", "0.01");

                if (slStr.isEmpty()) {
                    System.err.println("[ERROR] --sl=<price> is required for buy/sell");
                    System.exit(1);
                }

                double sl   = Double.parseDouble(slStr);
                double lots = Double.parseDouble(lotsStr);
                String dir  = "buy".equals(action) ? "LONG" : "SHORT";

                // Fetch latest price for ask/bid (use 1m candle close as approximation)
                double price = candleService.getLatest(sym, Timeframe.from("1"))
                        .map(c -> c.getClose()).orElse(0.0);
                double ask = price > 0 ? price + 0.30 : 0.0;
                double bid = price > 0 ? price         : 0.0;

                System.out.printf("%nPlacing %s market order — %s  qty=%.2f  SL=%.2f%n",
                        dir, instrument, lots, sl);
                System.out.println("Sending to broker...");

                try {
                    Long posId = brokerApiClient.placeOrder(instrument, dir, lots, ask, bid);
                    System.out.printf("%n  Order placed — broker position id: %d%n", posId);
                    System.out.printf("  Direction : %s%n", dir);
                    System.out.printf("  Lots      : %.2f%n", lots);

                    // Attach SL to the filled position
                    if (sl > 0) {
                        brokerApiClient.modifyPosition(posId, sl, 0);
                        System.out.printf("  SL        : %.2f (set on position)%n", sl);
                    }
                    System.out.println("  TP        : none");
                    System.out.printf("%n  Use --mode=trade --action=close --position-id=%d to close manually.%n", posId);
                } catch (BrokerApiClient.BrokerApiException e) {
                    System.err.println("[ERROR] Broker rejected order: " + e.getMessage());
                    System.exit(1);
                }
            }

            case "close" -> {
                String pidStr = getArg(args, "position-id", "");
                if (pidStr.isEmpty()) {
                    System.err.println("[ERROR] --position-id=<id> is required for close");
                    System.exit(1);
                }
                long posId = Long.parseLong(pidStr);
                System.out.printf("%nClosing broker position id=%d ...%n", posId);
                brokerApiClient.closePosition(posId);
                System.out.println("  Close request sent.");
            }

            case "positions" -> {
                System.out.println("\nFetching open positions from broker...");
                String json = brokerApiClient.getOpenPositions();
                System.out.println(json);
            }

            default -> {
                System.out.println("""
                        Usage: --mode=trade --action=<action> [options]

                        Actions:
                          buy        Place a LONG  market order
                          sell       Place a SHORT market order
                          close      Close a specific position
                          positions  List all open broker positions

                        Options:
                          --sl=<price>          Stop loss price           (required for buy/sell)
                          --lots=<size>         Lot size  (default: 0.01)
                          --symbol=<sym>        Override symbol
                          --position-id=<id>    Broker position id        (required for close)

                        Examples:
                          java -jar autotrader.jar --mode=trade --action=buy  --sl=4580.00
                          java -jar autotrader.jar --mode=trade --action=sell --sl=4650.00
                          java -jar autotrader.jar --mode=trade --action=close --position-id=123456
                          java -jar autotrader.jar --mode=trade --action=positions
                        """);
            }
        }
        System.exit(0);
    }

    // ── help ──────────────────────────────────────────────────────────────────

    private void printHelp() {
        System.out.println("""
                AutoTrader v1.0.0  —  Multi-Setup Strategy Runner

                Usage:  java -jar autotrader.jar --mode=<mode> [options]

                Modes:
                  auth-check    Validate credentials.json and exit
                  candles       Fetch and print historical candles then exit
                  paper         Paper trading — streams live candles, logs signals to DB
                  live          Executor mode — simulates or places real broker orders
                  backtest      Replay historical candles through the strategy
                  report        Generate Excel trade journal now
                  trade         Manual buy/sell/close for testing live connectivity

                Options:
                  --symbol=<sym>      Override configured symbols (single symbol, any mode)
                  --timeframe=<tf>    Override configured timeframe: 1, 3, 5, 15, 60  (default: from config)
                  --count=<n>         Candles to backtest  (default: 1500 ≈ 1 week on 3m)
                  --live=true         Place real broker orders in live mode  (default: false)

                  Symbols and timeframe default to trading.symbols / trading.timeframe in application.yml.
                  Use --symbol to override with a single instrument for that run.

                Examples:
                  java -jar autotrader.jar --mode=auth-check
                  java -jar autotrader.jar --mode=candles --symbol=VANTAGE:XAUUSD.tv --timeframe=5 --count=50
                  java -jar autotrader.jar --mode=paper
                  java -jar autotrader.jar --mode=paper --symbol=VANTAGE:BTCUSD
                  java -jar autotrader.jar --mode=backtest
                  java -jar autotrader.jar --mode=backtest --symbol=VANTAGE:XAUUSD.tv --count=800
                  java -jar autotrader.jar --mode=backtest --timeframe=1 --count=3000
                  java -jar autotrader.jar --mode=live
                  java -jar autotrader.jar --mode=live --live=true
                  java -jar autotrader.jar --mode=report
                """);
        System.exit(0);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String getArg(ApplicationArguments args, String name, String defaultValue) {
        var values = args.getOptionValues(name);
        return (values != null && !values.isEmpty()) ? values.get(0) : defaultValue;
    }

    /** Returns CLI --symbol override as a single-element list, or the full configured symbols list. */
    private List<String> getSymbolList(ApplicationArguments args) {
        var values = args.getOptionValues("symbol");
        return (values != null && !values.isEmpty()) ? values : configSymbols;
    }
}
