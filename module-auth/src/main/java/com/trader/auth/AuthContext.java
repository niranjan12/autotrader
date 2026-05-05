package com.trader.auth;

import com.trader.auth.model.BrokerCredentials;
import com.trader.auth.model.Credentials;
import com.trader.auth.model.TvCredentials;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * Shared authentication context — available as a Spring bean to all modules.
 *
 * Populated by {@link AuthConfig} after credentials are loaded and validated.
 * Other modules inject this bean to get session tokens and API credentials.
 *
 * Usage:
 * <pre>
 *   // In CandleService:
 *   String tvToken = authContext.getTvSessionId();
 *
 *   // In BrokerClient:
 *   String authHeader = authContext.getBrokerAuthHeader();
 *   String accountId  = authContext.getBrokerAccountId();
 * </pre>
 */
@Slf4j
@Getter
public class AuthContext {

    private final Credentials credentials;
    private final String tvAuthToken;

    public AuthContext(Credentials credentials, String tvAuthToken) {
        this.credentials  = credentials;
        this.tvAuthToken  = tvAuthToken;
        log.debug("AuthContext initialized with account: {}", credentials.getBroker().getAccountId());
    }

    // ── TradingView ───────────────────────────────────────────────────

    /** TradingView WebSocket auth token — JWT fetched from TV homepage */
    public String getTvAuthToken() {
        return tvAuthToken;
    }

    /** TradingView session ID */
    public String getTvSessionId() {
        return credentials.getTradingview().getSessionid();
    }

    /** Full Cookie header value for TradingView HTTP requests */
    public String getTvCookieHeader() {
        return credentials.getTradingview().toCookieHeader();
    }

    /** Raw TvCredentials object */
    public TvCredentials getTvCredentials() {
        return credentials.getTradingview();
    }

    // ── Broker ────────────────────────────────────────────────────────

    /** Authorization header value — "Bearer eyJ..." */
    public String getBrokerAuthHeader() {
        return credentials.getBroker().toAuthHeader();
    }

    /** Broker account ID (e.g. "6_7195555") */
    public String getBrokerAccountId() {
        return credentials.getBroker().getAccountId();
    }

    /** Broker REST API base URL */
    public String getBrokerBaseUrl() {
        return credentials.getBroker().getBaseUrl();
    }

    /** Broker locale (e.g. "in") */
    public String getBrokerLocale() {
        return credentials.getBroker().getLocale() != null
                ? credentials.getBroker().getLocale() : "en";
    }

    /** Raw BrokerCredentials object */
    public BrokerCredentials getBrokerCredentials() {
        return credentials.getBroker();
    }

    @Override
    public String toString() {
        return "AuthContext{account=" + getBrokerAccountId() +
               ", tvUser=" + maskSecret(getTvSessionId()) + "}";
    }

    /** Masks a secret for safe logging (shows first 4 chars only) */
    private static String maskSecret(String s) {
        if (s == null || s.length() < 5) return "****";
        return s.substring(0, 4) + "****";
    }
}
