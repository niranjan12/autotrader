package com.trader.auth.model;

import lombok.Data;

@Data
public class BrokerCredentials {

    /** Broker REST API base URL (e.g. https://tradingview.risk-vantagefx.com) */
    private String baseUrl;

    /** Broker account ID (e.g. 6_7195555) */
    private String accountId;

    /** JWT bearer token for broker API authentication */
    private String bearerToken;

    /** Locale for broker API requests (e.g. "in") */
    private String locale;

    /** Returns the Authorization header value */
    public String toAuthHeader() {
        return "Bearer " + bearerToken;
    }
}
