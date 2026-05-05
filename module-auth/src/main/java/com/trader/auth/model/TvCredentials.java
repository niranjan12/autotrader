package com.trader.auth.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class TvCredentials {

    /** TradingView session ID (from .tradingview.com cookie: sessionid) */
    private String sessionid;

    /** Session signature cookie (sessionid_sign) */
    @JsonProperty("sessionidSign")
    private String sessionidSign;

    /** Device token cookie (device_t) — optional */
    private String deviceT;

    /** Full raw cookie string — used as Cookie header in HTTP requests */
    private String cookieRaw;

    /** Returns the Cookie header value for TradingView HTTP requests */
    public String toCookieHeader() {
        if (cookieRaw != null && !cookieRaw.isBlank()) {
            return cookieRaw;
        }
        // Build minimal cookie string from individual fields
        StringBuilder sb = new StringBuilder();
        if (sessionid != null)     sb.append("sessionid=").append(sessionid).append("; ");
        if (sessionidSign != null) sb.append("sessionid_sign=").append(sessionidSign).append("; ");
        if (deviceT != null)       sb.append("device_t=").append(deviceT).append("; ");
        return sb.toString().stripTrailing().replaceAll(";$", "");
    }
}
