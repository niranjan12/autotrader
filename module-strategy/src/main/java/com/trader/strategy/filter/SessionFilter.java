package com.trader.strategy.filter;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/**
 * Trading session filter.
 *
 * Only trade during high-liquidity sessions:
 *   London : 07:00 – 12:00 UTC
 *   New York: 12:00 – 17:00 UTC
 */
public final class SessionFilter {

    private SessionFilter() {}

    /** Returns true if the given epoch-second timestamp falls inside London or NY session */
    public static boolean isInSession(long epochSeconds) {
        ZonedDateTime dt  = Instant.ofEpochSecond(epochSeconds).atZone(ZoneOffset.UTC);
        int hour = dt.getHour();
        int min  = dt.getMinute();
        // Express as minutes-since-midnight for clean comparison
        int tod = hour * 60 + min;
        return (tod >= 7 * 60 && tod < 12 * 60)   // London  07:00-12:00
            || (tod >= 12 * 60 && tod < 17 * 60);  // New York 12:00-17:00
    }

    /** Returns human-readable session name, or "Outside session" */
    public static String sessionName(long epochSeconds) {
        ZonedDateTime dt = Instant.ofEpochSecond(epochSeconds).atZone(ZoneOffset.UTC);
        int tod = dt.getHour() * 60 + dt.getMinute();
        if (tod >= 7 * 60 && tod < 12 * 60)  return "London";
        if (tod >= 12 * 60 && tod < 17 * 60) return "New York";
        return "Outside session";
    }
}
