package com.trader.auth;

import com.trader.auth.model.Credentials;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration for the Auth module.
 *
 * Bean initialization order:
 *   1. credentialsLoader()  — created first, no dependencies
 *   2. credentials()        — loads credentials.json; fails fast if missing/malformed
 *   3. authContext()        — validates TV session + broker token; fails fast if invalid
 *
 * If any bean creation fails, Spring context startup is aborted
 * and the application exits with a clear error message.
 */
@Slf4j
@Configuration
public class AuthConfig {

    @Bean
    public CredentialsLoader credentialsLoader() {
        return new CredentialsLoader();
    }

    @Bean
    public AuthValidator authValidator() {
        return new AuthValidator();
    }

    @Bean
    public BrokerAuthValidator brokerAuthValidator() {
        return new BrokerAuthValidator();
    }

    @Bean
    public TvAuthTokenFetcher tvAuthTokenFetcher() {
        return new TvAuthTokenFetcher();
    }

    /**
     * Loads credentials.json.
     * Fails Spring startup if file is missing or malformed.
     */
    @Bean
    public Credentials credentials(CredentialsLoader loader) {
        return loader.load();
    }

    /**
     * Validates credentials and creates the shared AuthContext bean.
     * Fails Spring startup if either validation fails.
     */
    @Bean
    public AuthContext authContext(Credentials credentials,
                                   AuthValidator tvValidator,
                                   BrokerAuthValidator brokerValidator,
                                   TvAuthTokenFetcher tvAuthTokenFetcher) {
        tvValidator.validate(credentials.getTradingview());
        brokerValidator.validate(credentials.getBroker());
        String tvAuthToken = tvAuthTokenFetcher.fetch(credentials.getTradingview());

        System.out.println("[AUTH] All checks passed. Ready to trade.  OK");
        System.out.println();

        return new AuthContext(credentials, tvAuthToken);
    }
}
