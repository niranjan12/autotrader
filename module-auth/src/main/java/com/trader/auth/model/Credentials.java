package com.trader.auth.model;

import lombok.Data;

/**
 * Root model for credentials.json.
 *
 * <pre>
 * {
 *   "tradingview": { "sessionid": "...", "sessionidSign": "...", ... },
 *   "broker":      { "baseUrl": "...", "accountId": "...", "bearerToken": "...", ... }
 * }
 * </pre>
 */
@Data
public class Credentials {
    private TvCredentials tradingview;
    private BrokerCredentials broker;
}
