package com.trader.executor.broker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trader.auth.AuthContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

/**
 * REST client for the Vantage FX broker API via TradingView's broker bridge.
 *
 * Base URL  : https://tradingview.risk-vantagefx.com
 * Auth      : Bearer token from AuthContext
 *
 * Endpoints used:
 *   POST   /api/accounts/{id}/orders           — place market order with SL/TP
 *   DELETE /api/accounts/{id}/positions/{pid}  — close an open position
 *   GET    /api/accounts/{id}/positions        — list open positions
 *
 * TradingView broker API response envelope:
 *   { "s": "ok",    "d": { ... } }
 *   { "s": "error", "errmsg": "..." }
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrokerApiClient {

    private final AuthContext  authContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build();

    private static final String ALPHANUM = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final SecureRandom RNG = new SecureRandom();

    /** Generates a short random request ID matching TradingView's format (e.g. "jrroBxl51h") */
    private static String newRequestId() {
        StringBuilder sb = new StringBuilder(10);
        for (int i = 0; i < 10; i++) sb.append(ALPHANUM.charAt(RNG.nextInt(ALPHANUM.length())));
        return sb.toString();
    }

    // ── Place order ───────────────────────────────────────────────────────────

    /**
     * Places a market order.
     *
     * Protocol: locale + requestId go as query params; body is form-encoded.
     * SL/TP are NOT part of the order request — set them via modifyPosition() after fill.
     *
     * @param instrument  e.g. "XAUUSD.TV"
     * @param direction   "LONG" or "SHORT"
     * @param lotSize     e.g. 0.01
     * @param currentAsk  current ask price (for broker latency tracking)
     * @param currentBid  current bid price (for broker latency tracking)
     * @return broker position ID
     */
    public Long placeOrder(String instrument, String direction,
                           double lotSize, double currentAsk, double currentBid) {

        String side      = "LONG".equals(direction) ? "buy" : "sell";
        String requestId = newRequestId();

        String url = baseUrl() + "/api/accounts/" + authContext.getBrokerAccountId() + "/orders"
                + "?locale=" + authContext.getBrokerLocale()
                + "&requestId=" + requestId;

        RequestBody formBody = new FormBody.Builder()
                .add("instrument", instrument)
                .add("qty",        String.format("%.2f", lotSize))
                .add("side",       side)
                .add("type",       "market")
                .add("currentAsk", String.valueOf(currentAsk))
                .add("currentBid", String.valueOf(currentBid))
                .build();

        log.info("Placing {} order: {} qty={} ask={} bid={} requestId={}", side, instrument, lotSize, currentAsk, currentBid, requestId);

        try {
            String response = postForm(url, formBody);
            JsonNode root = objectMapper.readTree(response);

            if (!"ok".equals(root.path("s").asText())) {
                String err = root.path("errmsg").asText("unknown error");
                throw new BrokerApiException("Order rejected by broker: " + err);
            }

            long positionId = root.path("d").path("orderId").asLong();
            log.info("Order placed — broker position id={}", positionId);
            return positionId;

        } catch (IOException e) {
            throw new BrokerApiException("Failed to place order: " + e.getMessage(), e);
        }
    }

    /**
     * Sets or updates SL and TP on an existing position.
     * Called after order fills to attach risk parameters.
     *
     * @param positionId  broker position ID returned by placeOrder
     * @param stopLoss    SL price (0 to skip)
     * @param takeProfit  TP price (0 to skip)
     */
    public void modifyPosition(Long positionId, double stopLoss, double takeProfit) {
        if (stopLoss <= 0 && takeProfit <= 0) return;

        String url = baseUrl() + "/api/accounts/" + authContext.getBrokerAccountId()
                + "/positions/" + positionId
                + "?locale=" + authContext.getBrokerLocale();

        FormBody.Builder form = new FormBody.Builder();
        if (stopLoss   > 0) form.add("stopLoss",   String.valueOf(stopLoss));
        if (takeProfit > 0) form.add("takeProfit",  String.valueOf(takeProfit));
        RequestBody body = form.build();

        log.info("Modifying position {}: SL={} TP={}", positionId, stopLoss, takeProfit);

        // Retry up to 3 times — position may not be visible immediately after order fill
        int attempts = 3;
        for (int i = 1; i <= attempts; i++) {
            try {
                Thread.sleep(i == 1 ? 500 : 800);
                if (i > 1) log.info("modifyPosition retry {}/{} for position {}", i, attempts, positionId);
                String response = putForm(url, body);
                JsonNode root = objectMapper.readTree(response);
                if ("ok".equals(root.path("s").asText())) {
                    log.info("Position {} modified — SL={} TP={}", positionId, stopLoss, takeProfit);
                    return;
                }
                String err = root.path("errmsg").asText("unknown");
                log.warn("modifyPosition attempt {}: {}", i, err);
            } catch (IOException e) {
                log.warn("modifyPosition attempt {} failed: {}", i, e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        log.error("Failed to set SL/TP on position {} after {} attempts", positionId, attempts);
    }

    // ── Close position ────────────────────────────────────────────────────────

    /**
     * Closes an open position by broker position ID.
     * Called when SL/TP is detected locally to ensure broker-side consistency.
     */
    public void closePosition(Long brokerPositionId) {
        String url = baseUrl() + "/api/accounts/" + authContext.getBrokerAccountId()
                + "/positions/" + brokerPositionId
                + "?locale=" + authContext.getBrokerLocale();
        log.info("Closing broker position id={}", brokerPositionId);

        try {
            String response = delete(url);
            JsonNode root = objectMapper.readTree(response);

            if ("ok".equals(root.path("s").asText())) {
                log.info("Broker position {} closed successfully", brokerPositionId);
            } else {
                String err = root.path("errmsg").asText("unknown error");
                // Position already closed by SL/TP server-side — not an error
                log.warn("Broker close response for position {} — may already be closed: {}", brokerPositionId, err);
            }
        } catch (IOException e) {
            log.error("Failed to close broker position {}: {}", brokerPositionId, e.getMessage(), e);
        }
    }

    // ── List positions ────────────────────────────────────────────────────────

    /**
     * Returns the raw JSON of all open positions.
     * Used to verify broker state on startup or after reconnect.
     */
    public String getOpenPositions() {
        String url = baseUrl() + "/api/accounts/" + authContext.getBrokerAccountId() + "/positions";
        try {
            return get(url);
        } catch (IOException e) {
            throw new BrokerApiException("Failed to fetch positions: " + e.getMessage(), e);
        }
    }

    // ── HTTP helpers ──────────────────────────────────────────────────────────

    private String postForm(String url, RequestBody body) throws IOException {
        Request req = new Request.Builder()
                .url(url)
                .addHeader("Authorization", authContext.getBrokerAuthHeader())
                .post(body)
                .build();
        return execute(req);
    }

    private String putForm(String url, RequestBody body) throws IOException {
        Request req = new Request.Builder()
                .url(url)
                .addHeader("Authorization", authContext.getBrokerAuthHeader())
                .put(body)
                .build();
        return execute(req);
    }

    private String delete(String url) throws IOException {
        // Send empty form body — broker requires Content-Type: application/x-www-form-urlencoded even on DELETE
        RequestBody emptyForm = new FormBody.Builder().build();
        Request req = new Request.Builder()
                .url(url)
                .addHeader("Authorization", authContext.getBrokerAuthHeader())
                .delete(emptyForm)
                .build();
        return execute(req);
    }

    private String get(String url) throws IOException {
        Request req = new Request.Builder()
                .url(url)
                .addHeader("Authorization", authContext.getBrokerAuthHeader())
                .get()
                .build();
        return execute(req);
    }

    private String execute(Request req) throws IOException {
        try (Response response = http.newCall(req).execute()) {
            String body = response.body() != null ? response.body().string() : "{}";
            if (!response.isSuccessful()) {
                log.error("Broker API HTTP {} — URL: {} — Response: {}", response.code(), req.url(), body);
            }
            return body;
        }
    }

    private String baseUrl() {
        return authContext.getBrokerBaseUrl();
    }

    // ── Exception ─────────────────────────────────────────────────────────────

    public static class BrokerApiException extends RuntimeException {
        public BrokerApiException(String msg)             { super(msg); }
        public BrokerApiException(String msg, Throwable t){ super(msg, t); }
    }
}
