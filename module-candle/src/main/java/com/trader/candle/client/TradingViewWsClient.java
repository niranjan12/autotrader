package com.trader.candle.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trader.candle.model.Candle;
import com.trader.candle.model.CandleRequest;
import com.trader.candle.util.TvMessageUtil;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import okio.ByteString;

import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Low-level TradingView WebSocket client.
 *
 * Protocol flow:
 *   1. Connect to wss://data.tradingview.com/socket.io/websocket
 *   2. Server sends session info  → client sends set_auth_token
 *   3. Client sends chart_create_session
 *   4. Client sends resolve_symbol
 *   5. Client sends create_series  (historical count + timeframe)
 *   6. Server sends timescale_update / du messages with OHLCV bars
 *   7. For live streaming: keep connection open, server sends du for each new bar
 */
@Slf4j
public class TradingViewWsClient extends WebSocketListener {

    private static final String WS_URL =
            "wss://data.tradingview.com/socket.io/websocket" +
            "?from=chart%2F&date=&type=chart";

    private static final String ORIGIN  = "https://www.tradingview.com";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String authToken;
    private final OkHttpClient httpClient;

    private WebSocket ws;
    private String    chartSession;
    private String    seriesId;
    private CandleRequest activeRequest;

    private final List<Candle> historicalCandles = new ArrayList<>();
    private CompletableFuture<List<Candle>> historicalFuture;

    private final List<Consumer<Candle>> liveListeners = new CopyOnWriteArrayList<>();

    private volatile boolean reconnectEnabled = false;
    private int reconnectAttempts = 0;
    private final ScheduledExecutorService reconnectScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "tv-ws-reconnect");
                t.setDaemon(true);
                return t;
            });

    public TradingViewWsClient(String authToken, int connectTimeoutSec) {
        this(authToken, connectTimeoutSec, null, null);
    }

    /**
     * @param proxyAddress  SOCKS5 proxy address (host:port), or null to connect directly
     * @param proxyCredentials  "username:password", or null if no auth required
     */
    public TradingViewWsClient(String authToken, int connectTimeoutSec,
                                String proxyAddress, String proxyCredentials) {
        this.authToken = authToken;

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(20, TimeUnit.SECONDS);

        if (proxyAddress != null && !proxyAddress.isBlank()) {
            String[] parts = proxyAddress.split(":");
            String   host  = parts[0];
            int      port  = Integer.parseInt(parts[1]);

            Proxy proxy = new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(host, port));
            builder.proxy(proxy);

            // SOCKS5 auth uses java.net.Authenticator, not OkHttp's proxyAuthenticator
            if (proxyCredentials != null && !proxyCredentials.isBlank()) {
                String[] creds = proxyCredentials.split(":", 2);
                Authenticator.setDefault(new Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        if (getRequestingHost().equalsIgnoreCase(host)
                                && getRequestingPort() == port) {
                            return new PasswordAuthentication(creds[0], creds[1].toCharArray());
                        }
                        return null;
                    }
                });
            }
            log.info("TradingViewWsClient using SOCKS5 proxy: {}", proxyAddress);
        }

        this.httpClient = builder.build();
    }

    // ── Public API ───────────────────────────────────────────────────────

    public List<Candle> fetchHistorical(CandleRequest request, int timeoutSec) {
        this.activeRequest    = request;
        this.historicalFuture = new CompletableFuture<>();
        this.historicalCandles.clear();

        connect();

        try {
            List<Candle> result = historicalFuture.get(timeoutSec, TimeUnit.SECONDS);
            if (!request.isStreamLive()) disconnect();
            return result;
        } catch (Exception e) {
            log.error("Historical fetch timed out or failed for {}", request.getSymbol(), e);
            disconnect();
            return Collections.emptyList();
        }
    }

    public void addLiveListener(Consumer<Candle> listener) {
        liveListeners.add(listener);
    }

    public void removeLiveListener(Consumer<Candle> listener) {
        liveListeners.remove(listener);
    }

    public void disconnect() {
        reconnectEnabled = false;
        reconnectScheduler.shutdownNow();
        if (ws != null) {
            ws.close(1000, "Client closing");
        }
    }

    // ── WebSocket lifecycle ──────────────────────────────────────────────

    private void connect() {
        chartSession = TvMessageUtil.randomSessionId("cs");
        seriesId     = TvMessageUtil.randomSessionId("s");

        Request request = new Request.Builder()
                .url(WS_URL)
                .addHeader("Origin", ORIGIN)
                .addHeader("User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                        "AppleWebKit/537.36 (KHTML, like Gecko) " +
                        "Chrome/120.0.0.0 Safari/537.36")
                .build();

        log.debug("Connecting to TradingView WebSocket...");
        ws = httpClient.newWebSocket(request, this);
    }

    @Override
    public void onOpen(WebSocket webSocket, Response response) {
        log.info("WebSocket connected — setting up chart session");
        if (activeRequest != null && activeRequest.isStreamLive()) {
            reconnectEnabled = true;
        }

        send(TvMessageUtil.buildMessage("set_auth_token", authToken));
        send(TvMessageUtil.buildMessage("chart_create_session", chartSession, ""));

        String symbolInit = String.format(
                "{\"symbol\":\"%s\",\"adjustment\":\"splits\"}",
                activeRequest.getSymbol());
        send(TvMessageUtil.buildMessage("resolve_symbol", chartSession,
                "symbol_" + seriesId, "=" + symbolInit));

        send(TvMessageUtil.buildMessage("create_series",
                chartSession,
                seriesId,
                "s" + seriesId,
                "symbol_" + seriesId,
                activeRequest.getTimeframe().tvCode,
                activeRequest.getHistoryCount(),
                ""));
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
        if (TvMessageUtil.isHeartbeat(text)) {
            send(TvMessageUtil.heartbeatResponse(text));
            return;
        }
        for (String payload : TvMessageUtil.extractPayloads(text)) {
            processPayload(payload);
        }
    }

    @Override
    public void onMessage(WebSocket webSocket, ByteString bytes) {
        onMessage(webSocket, bytes.utf8());
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable t, Response response) {
        log.error("WebSocket failure: {}", t.getMessage(), t);
        ws = null;
        if (historicalFuture != null && !historicalFuture.isDone()) {
            historicalFuture.completeExceptionally(t);
        } else if (reconnectEnabled && !liveListeners.isEmpty()) {
            scheduleReconnect();
        }
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
        log.info("WebSocket closed: {} — {}", code, reason);
        ws = null;
        if (code != 1000 && reconnectEnabled && !liveListeners.isEmpty()) {
            scheduleReconnect();
        }
    }

    private void scheduleReconnect() {
        long delaySec = Math.min(5L * (1L << Math.min(reconnectAttempts, 6)), 60L);
        log.warn("Live stream dropped — reconnecting in {}s (attempt {})...", delaySec, reconnectAttempts + 1);
        reconnectAttempts++;
        reconnectScheduler.schedule(() -> {
            if (!reconnectEnabled) return;
            log.info("Reconnecting to TradingView WebSocket...");
            historicalCandles.clear();
            historicalFuture = new CompletableFuture<>();
            connect();
        }, delaySec, TimeUnit.SECONDS);
    }

    // ── Message processing ───────────────────────────────────────────────

    private void processPayload(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            String method = root.path("m").asText();

            switch (method) {
                case "timescale_update" -> handleTimescaleUpdate(root);
                case "du"               -> handleDataUpdate(root);
                case "series_completed" -> handleSeriesCompleted();
                case "symbol_error"     -> handleSymbolError(root);
                case "critical_error"   -> handleCriticalError(root);
                default -> log.trace("Ignoring TV message: {}", method);
            }
        } catch (Exception e) {
            log.warn("Failed to process payload: {}", json.substring(0, Math.min(json.length(), 200)), e);
        }
    }

    private void handleTimescaleUpdate(JsonNode root) {
        JsonNode params = root.path("p");
        if (params.size() < 2) return;
        parseBars(params.get(1), false);
    }

    private void handleDataUpdate(JsonNode root) {
        JsonNode params = root.path("p");
        if (params.size() < 2) return;
        boolean isLive = historicalFuture != null && historicalFuture.isDone();
        parseBars(params.get(1), isLive);
    }

    private void parseBars(JsonNode data, boolean isLive) {
        JsonNode seriesNode = data.path(seriesId);
        if (seriesNode.isMissingNode()) {
            if (data.isObject() && data.fields().hasNext()) {
                seriesNode = data.fields().next().getValue().path("s");
            }
        } else {
            seriesNode = seriesNode.path("s");
        }

        if (seriesNode.isMissingNode() || !seriesNode.isArray()) return;

        int barCount = seriesNode.size();
        for (int i = 0; i < barCount; i++) {
            // In a live du message, all bars except the last are closed bars;
            // only the last bar is the currently forming candle.
            boolean isFormingBar = isLive && (i == barCount - 1);
            Candle candle = parseBar(seriesNode.get(i), isFormingBar);
            if (candle == null) continue;

            if (isLive) {
                log.debug("Live bar ({}): {}", isFormingBar ? "forming" : "closed", candle);
                liveListeners.forEach(l -> l.accept(candle));
            } else {
                historicalCandles.add(candle);
                log.trace("Historical bar #{}: {}", historicalCandles.size(), candle);
            }
        }
    }

    private Candle parseBar(JsonNode bar, boolean isLive) {
        try {
            JsonNode v = bar.path("v");
            if (!v.isArray() || v.size() < 5) return null;

            return Candle.builder()
                    .symbol(activeRequest.getSymbol())
                    .timeframe(activeRequest.getTimeframe())
                    .timestamp((long) v.get(0).asDouble())
                    .open(v.get(1).asDouble())
                    .high(v.get(2).asDouble())
                    .low(v.get(3).asDouble())
                    .close(v.get(4).asDouble())
                    .volume(v.size() > 5 ? v.get(5).asDouble() : 0)
                    .live(isLive)
                    .build();
        } catch (Exception e) {
            log.warn("Failed to parse bar: {}", bar, e);
            return null;
        }
    }

    private void handleSeriesCompleted() {
        log.info("Historical load complete — {} candles received for {}",
                historicalCandles.size(), activeRequest.getSymbol());
        historicalCandles.sort((a, b) -> Long.compare(a.getTimestamp(), b.getTimestamp()));
        if (historicalFuture != null && !historicalFuture.isDone()) {
            historicalFuture.complete(new ArrayList<>(historicalCandles));
        }
        reconnectAttempts = 0;
    }

    private void handleSymbolError(JsonNode root) {
        String error = root.path("p").path(2).asText("unknown symbol error");
        log.error("Symbol error from TradingView: {}", error);
        if (historicalFuture != null && !historicalFuture.isDone()) {
            historicalFuture.completeExceptionally(new RuntimeException("Symbol error: " + error));
        }
    }

    private void handleCriticalError(JsonNode root) {
        String error = root.toString();
        log.error("Critical error from TradingView: {}", error);
        if (historicalFuture != null && !historicalFuture.isDone()) {
            historicalFuture.completeExceptionally(new RuntimeException("Critical error: " + error));
        }
    }

    private void send(String message) {
        if (ws != null) {
            log.trace(">> {}", message.substring(0, Math.min(message.length(), 120)));
            ws.send(message);
        }
    }
}
