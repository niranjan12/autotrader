package com.trader.auth;

import com.trader.auth.model.TvCredentials;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fetches the TradingView WebSocket auth token from the TV homepage.
 *
 * The WebSocket auth token is a JWT embedded in the page HTML as:
 *   "auth_token":"eyJ..."
 * It is different from the sessionid cookie and is required for
 * authenticated WebSocket connections (e.g. broker symbols).
 */
@Slf4j
public class TvAuthTokenFetcher {

    private static final String TV_HOME = "https://www.tradingview.com/";
    private static final Pattern AUTH_TOKEN_PATTERN =
            Pattern.compile("\"auth_token\"\\s*:\\s*\"([^\"]+)\"");

    private final OkHttpClient httpClient;

    public TvAuthTokenFetcher() {
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
    }

    /**
     * Fetches the auth token from TradingView homepage.
     *
     * @return JWT auth token string
     * @throws AuthValidator.AuthException if token cannot be extracted
     */
    public String fetch(TvCredentials tv) {
        System.out.println("[AUTH] Fetching TradingView WebSocket auth token...");

        Request request = new Request.Builder()
                .url(TV_HOME)
                .addHeader("Cookie", tv.toCookieHeader())
                .addHeader("User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                        "AppleWebKit/537.36 (KHTML, like Gecko) " +
                        "Chrome/120.0.0.0 Safari/537.36")
                .addHeader("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .addHeader("Accept-Language", "en-US,en;q=0.5")
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (response.code() != 200) {
                throw new AuthValidator.AuthException(
                        "Failed to fetch TradingView page: HTTP " + response.code());
            }

            String body = response.body() != null ? response.body().string() : "";
            return extractAuthToken(body);

        } catch (AuthValidator.AuthException e) {
            throw e;
        } catch (IOException e) {
            throw new AuthValidator.AuthException(
                    "Could not reach TradingView: " + e.getMessage(), e);
        }
    }

    private String extractAuthToken(String html) {
        Matcher m = AUTH_TOKEN_PATTERN.matcher(html);
        if (m.find()) {
            String token = m.group(1);
            log.debug("Extracted TV auth token (length={})", token.length());
            System.out.println("[AUTH] TradingView auth token fetched      OK");
            return token;
        }
        // Session may be expired — page didn't contain auth token
        throw new AuthValidator.AuthException(
                "Could not extract auth_token from TradingView page. " +
                "Your session may have expired — refresh sessionid in credentials.json.");
    }
}
