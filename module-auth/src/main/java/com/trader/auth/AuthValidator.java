package com.trader.auth;

import com.trader.auth.model.TvCredentials;
import lombok.extern.slf4j.Slf4j;

/**
 * Validates TradingView credentials structure.
 *
 * Does NOT make a live HTTP call — TradingView API endpoints are unstable
 * and the session is fully validated when the WebSocket connects.
 * This check ensures the credentials file is well-formed and non-empty.
 */
@Slf4j
public class AuthValidator {

    /**
     * Validates that TradingView session cookies are present and non-blank.
     *
     * @throws AuthException if sessionid is missing
     */
    public void validate(TvCredentials tv) {
        System.out.println("[AUTH] Validating TradingView credentials...");

        if (tv.getSessionid() == null || tv.getSessionid().isBlank()) {
            throw new AuthException("TradingView sessionid is empty — check credentials.json");
        }

        String cookie = tv.toCookieHeader();
        if (cookie.isBlank()) {
            throw new AuthException("TradingView cookie is empty — check credentials.json");
        }

        log.debug("TradingView sessionid present (length={})", tv.getSessionid().length());
        System.out.println("[AUTH] TradingView credentials present     OK");
    }

    /** Thrown when TradingView credential validation fails */
    public static class AuthException extends RuntimeException {
        public AuthException(String message) { super(message); }
        public AuthException(String message, Throwable cause) { super(message, cause); }
    }
}
