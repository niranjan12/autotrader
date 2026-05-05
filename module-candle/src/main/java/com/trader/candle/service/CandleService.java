package com.trader.candle.service;

import com.trader.auth.AuthContext;
import com.trader.candle.client.TradingViewWsClient;
import com.trader.candle.model.Candle;
import com.trader.candle.model.CandleRequest;
import com.trader.candle.model.Timeframe;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * High-level Candle Service.
 *
 * Fetches historical and live OHLCV candles from TradingView WebSocket.
 * Uses {@link AuthContext} for the TV session token.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CandleService {

    private final AuthContext authContext;

    @Value("${tradingview.websocket.connect-timeout-sec:30}")
    private int connectTimeoutSec;

    @Value("${tradingview.websocket.default-history-count:300}")
    private int defaultHistoryCount;

    @Value("${tradingview.proxy.enabled:false}")
    private boolean proxyEnabled;

    @Value("${tradingview.proxy.host:}")
    private String proxyHost;

    @Value("${tradingview.proxy.port:1080}")
    private int proxyPort;

    @Value("${tradingview.proxy.username:}")
    private String proxyUsername;

    @Value("${tradingview.proxy.password:}")
    private String proxyPassword;

    private final Map<String, TradingViewWsClient> activeStreams = new ConcurrentHashMap<>();
    private final Map<String, Deque<Candle>> candleCache = new ConcurrentHashMap<>();
    private static final int MAX_CACHE_SIZE = 2000;

    // ── Historical ────────────────────────────────────────────────────────

    public List<Candle> getHistorical(String symbol, Timeframe timeframe, int count) {
        log.info("Fetching {} historical candles for {} [{}]", count, symbol, timeframe);

        CandleRequest request = CandleRequest.builder()
                .symbol(symbol)
                .timeframe(timeframe)
                .historyCount(count)
                .streamLive(false)
                .build();

        TradingViewWsClient client = newClient();
        List<Candle> candles = client.fetchHistorical(request, connectTimeoutSec + 20);

        if (candles.isEmpty()) {
            log.warn("No candles returned for {} [{}]", symbol, timeframe);
        } else {
            log.info("Received {} candles for {} [{}] — {} to {}",
                    candles.size(), symbol, timeframe,
                    candles.get(0).getDateTimeUtc(),
                    candles.get(candles.size() - 1).getDateTimeUtc());

            String key = cacheKey(symbol, timeframe);
            Deque<Candle> cache = candleCache.computeIfAbsent(key, k -> new ArrayDeque<>());
            synchronized (cache) {
                cache.clear();
                cache.addAll(candles);
            }
        }

        return candles;
    }

    public List<Candle> getHistorical(String symbol, Timeframe timeframe) {
        return getHistorical(symbol, timeframe, defaultHistoryCount);
    }

    public List<Candle> getHistorical(String symbol, String timeframe, int count) {
        return getHistorical(symbol, Timeframe.from(timeframe), count);
    }

    // ── Latest candle ─────────────────────────────────────────────────────

    public Optional<Candle> getLatest(String symbol, Timeframe timeframe) {
        String key = cacheKey(symbol, timeframe);
        Deque<Candle> cache = candleCache.get(key);
        if (cache != null && !cache.isEmpty()) {
            return Optional.of(cache.peekLast());
        }
        List<Candle> candles = getHistorical(symbol, timeframe, 5);
        return candles.isEmpty() ? Optional.empty() : Optional.of(candles.get(candles.size() - 1));
    }

    public Optional<Candle> getLatest(String symbol, String timeframe) {
        return getLatest(symbol, Timeframe.from(timeframe));
    }

    // ── Live streaming ─────────────────────────────────────────────────────

    public String streamLive(String symbol, Timeframe timeframe,
                             int historyCount, Consumer<Candle> onCandle) {
        String key = cacheKey(symbol, timeframe);
        stopStream(key);

        log.info("Starting live stream for {} [{}] — preloading {} candles", symbol, timeframe, historyCount);

        CandleRequest request = CandleRequest.builder()
                .symbol(symbol)
                .timeframe(timeframe)
                .historyCount(historyCount)
                .streamLive(true)
                .build();

        TradingViewWsClient client = newClient();

        Consumer<Candle> wrappedListener = candle -> {
            updateCache(key, candle);
            onCandle.accept(candle);
        };
        client.addLiveListener(wrappedListener);

        CompletableFuture.runAsync(() -> {
            List<Candle> history = client.fetchHistorical(request, connectTimeoutSec + 30);
            if (!history.isEmpty()) {
                Deque<Candle> cache = candleCache.computeIfAbsent(key, k -> new ArrayDeque<>());
                synchronized (cache) { cache.clear(); cache.addAll(history); }
                log.info("Live stream for {} ready — {} historical bars preloaded", symbol, history.size());
            }
        });

        activeStreams.put(key, client);
        return key;
    }

    public String streamLive(String symbol, String timeframe,
                             int historyCount, Consumer<Candle> onCandle) {
        return streamLive(symbol, Timeframe.from(timeframe), historyCount, onCandle);
    }

    public void stopStream(String streamKey) {
        TradingViewWsClient client = activeStreams.remove(streamKey);
        if (client != null) {
            log.info("Stopping live stream: {}", streamKey);
            client.disconnect();
        }
    }

    public void stopAllStreams() {
        new HashSet<>(activeStreams.keySet()).forEach(this::stopStream);
    }

    // ── Cache access ──────────────────────────────────────────────────────

    public List<Candle> getCached(String symbol, Timeframe timeframe) {
        String key = cacheKey(symbol, timeframe);
        Deque<Candle> cache = candleCache.get(key);
        if (cache == null) return Collections.emptyList();
        synchronized (cache) { return new ArrayList<>(cache); }
    }

    public void clearCache(String symbol, Timeframe timeframe) {
        candleCache.remove(cacheKey(symbol, timeframe));
    }

    // ── Internals ─────────────────────────────────────────────────────────

    private TradingViewWsClient newClient() {
        if (proxyEnabled && !proxyHost.isBlank()) {
            String address     = proxyHost + ":" + proxyPort;
            String credentials = (!proxyUsername.isBlank() && !proxyPassword.isBlank())
                    ? proxyUsername + ":" + proxyPassword : null;
            return new TradingViewWsClient(authContext.getTvAuthToken(), connectTimeoutSec,
                    address, credentials);
        }
        return new TradingViewWsClient(authContext.getTvAuthToken(), connectTimeoutSec);
    }

    private void updateCache(String key, Candle candle) {
        Deque<Candle> cache = candleCache.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (cache) {
            if (!cache.isEmpty() && cache.peekLast().getTimestamp() == candle.getTimestamp()) {
                cache.pollLast();
            }
            cache.addLast(candle);
            while (cache.size() > MAX_CACHE_SIZE) cache.pollFirst();
        }
    }

    private String cacheKey(String symbol, Timeframe tf) {
        return symbol.toUpperCase() + ":" + tf.tvCode;
    }

    @PreDestroy
    public void shutdown() {
        log.info("Shutting down CandleService — closing {} active streams", activeStreams.size());
        stopAllStreams();
    }
}
