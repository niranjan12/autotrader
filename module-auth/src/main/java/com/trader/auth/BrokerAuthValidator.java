package com.trader.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trader.auth.model.BrokerCredentials;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/**
 * Validates the Vantage broker JWT bearer token.
 *
 * Performs two checks:
 *   1. JWT expiry check (decode payload, read 'exp' claim)
 *   2. Live API call to GET /api/accounts/{id}/positions
 */
@Slf4j
public class BrokerAuthValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OkHttpClient httpClient;

    public BrokerAuthValidator() {
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build();
    }

    /**
     * Validates the broker token.
     *
     * @throws BrokerAuthException if token is expired or API call fails
     */
    public void validate(BrokerCredentials broker) {
        System.out.println("[AUTH] Validating broker token...");

        checkJwtExpiry(broker.getBearerToken());
        callPositionsApi(broker);

        System.out.println("[AUTH] Broker token valid                  OK");
    }

    /**
     * Decodes the JWT payload and checks the 'exp' claim.
     * Warns if expiring within 24 hours; fails if already expired.
     */
    private void checkJwtExpiry(String bearerToken) {
        try {
            String[] parts = bearerToken.split("\\.");
            if (parts.length < 2) {
                log.warn("Bearer token does not look like a JWT — skipping expiry check");
                return;
            }

            // JWT payload is the second segment (base64url-encoded)
            String payloadJson = new String(
                    Base64.getUrlDecoder().decode(padBase64(parts[1])),
                    StandardCharsets.UTF_8);

            JsonNode payload = MAPPER.readTree(payloadJson);
            if (!payload.has("exp")) {
                log.debug("JWT has no 'exp' claim — skipping expiry check");
                return;
            }

            long expEpoch = payload.path("exp").asLong();
            Instant expiry = Instant.ofEpochSecond(expEpoch);
            Instant now    = Instant.now();

            if (now.isAfter(expiry)) {
                throw new BrokerAuthException(
                        "Broker bearer token has EXPIRED at " + expiry +
                        ". Rotate your token in credentials.json.");
            }

            long hoursLeft = ChronoUnit.HOURS.between(now, expiry);
            long daysLeft  = ChronoUnit.DAYS.between(now, expiry);

            if (hoursLeft < 24) {
                System.out.println("[AUTH] WARNING: Broker token expires in " + hoursLeft + " hour(s)!");
            } else {
                log.debug("Broker JWT expires in {} days ({} hours)", daysLeft, hoursLeft);
                System.out.println("[AUTH] Broker token expires in " + daysLeft + " day(s)");
            }

        } catch (BrokerAuthException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Could not decode JWT for expiry check: {}", e.getMessage());
            // Non-fatal — proceed to live API check
        }
    }

    /**
     * Makes a live API call to verify the token works against the broker.
     */
    private void callPositionsApi(BrokerCredentials broker) {
        String url = broker.getBaseUrl().stripTrailing() +
                     "/api/accounts/" + broker.getAccountId() + "/positions";

        log.debug("Calling broker positions API: {}", url);

        Request request = new Request.Builder()
                .url(url)
                .addHeader("Authorization", broker.toAuthHeader())
                .addHeader("Accept", "application/json")
                .addHeader("locale", broker.getLocale() != null ? broker.getLocale() : "en")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            int code = response.code();
            log.debug("Broker positions API response: {}", code);

            if (code == 401) {
                throw new BrokerAuthException(
                        "Broker token rejected (401 Unauthorized). " +
                        "Rotate your bearerToken in credentials.json.");
            }
            if (code == 403) {
                throw new BrokerAuthException(
                        "Broker token forbidden (403). " +
                        "Check accountId and token permissions in credentials.json.");
            }
            if (code >= 500) {
                throw new BrokerAuthException("Broker API server error: " + code +
                        ". The broker may be temporarily unavailable.");
            }
            if (code != 200) {
                log.warn("Broker positions API returned {}, proceeding cautiously", code);
            }

        } catch (BrokerAuthException e) {
            throw e;
        } catch (IOException e) {
            throw new BrokerAuthException(
                    "Cannot reach broker API at " + broker.getBaseUrl() +
                    ": " + e.getMessage(), e);
        }
    }

    /** Pads base64url-encoded string to a multiple of 4 characters */
    private static String padBase64(String base64) {
        int padding = (4 - base64.length() % 4) % 4;
        return base64 + "=".repeat(padding);
    }

    /** Thrown when broker token validation fails */
    public static class BrokerAuthException extends RuntimeException {
        public BrokerAuthException(String message) { super(message); }
        public BrokerAuthException(String message, Throwable cause) { super(message, cause); }
    }
}
