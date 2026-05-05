package com.trader.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trader.auth.model.Credentials;
import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Loads and deserializes credentials.json from the filesystem.
 *
 * Search order:
 *   1. Path specified by system property:   -Dcredentials.path=/path/to/credentials.json
 *   2. Current working directory:           ./credentials.json
 *   3. User home directory:                 ~/credentials.json
 */
@Slf4j
public class CredentialsLoader {

    private static final String FILE_NAME = "credentials.json";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<Path> searchPaths;

    public CredentialsLoader() {
        String customPath = System.getProperty("credentials.path");
        this.searchPaths = customPath != null
                ? List.of(Paths.get(customPath))
                : List.of(
                    Paths.get(System.getProperty("user.dir"), FILE_NAME),
                    Paths.get(System.getProperty("user.home"), FILE_NAME)
                  );
    }

    /**
     * Loads credentials from the first found credentials.json.
     *
     * @throws CredentialsException if file not found or JSON is malformed
     */
    public Credentials load() {
        System.out.println("[AUTH] Loading credentials.json...");

        Path found = searchPaths.stream()
                .filter(Files::exists)
                .findFirst()
                .orElseThrow(() -> new CredentialsException(
                        "credentials.json not found. Searched:\n" +
                        searchPaths.stream()
                                   .map(Path::toAbsolutePath)
                                   .map(Path::toString)
                                   .reduce("", (a, b) -> a + "  " + b + "\n") +
                        "Copy credentials.example.json → credentials.json and fill in your values."));

        log.debug("Found credentials file at: {}", found.toAbsolutePath());

        try {
            Credentials creds = MAPPER.readValue(found.toFile(), Credentials.class);
            validateStructure(creds);
            System.out.println("[AUTH] credentials.json loaded             OK");
            return creds;
        } catch (IOException e) {
            throw new CredentialsException("Failed to parse credentials.json: " + e.getMessage(), e);
        }
    }

    private void validateStructure(Credentials creds) {
        if (creds.getTradingview() == null) {
            throw new CredentialsException("credentials.json: missing 'tradingview' section");
        }
        if (creds.getTradingview().getSessionid() == null || creds.getTradingview().getSessionid().isBlank()) {
            throw new CredentialsException("credentials.json: tradingview.sessionid is empty");
        }
        if (creds.getBroker() == null) {
            throw new CredentialsException("credentials.json: missing 'broker' section");
        }
        if (creds.getBroker().getBearerToken() == null || creds.getBroker().getBearerToken().isBlank()) {
            throw new CredentialsException("credentials.json: broker.bearerToken is empty");
        }
        if (creds.getBroker().getAccountId() == null || creds.getBroker().getAccountId().isBlank()) {
            throw new CredentialsException("credentials.json: broker.accountId is empty");
        }
    }

    /** Thrown when credentials.json is missing, malformed, or incomplete */
    public static class CredentialsException extends RuntimeException {
        public CredentialsException(String message) { super(message); }
        public CredentialsException(String message, Throwable cause) { super(message, cause); }
    }
}
