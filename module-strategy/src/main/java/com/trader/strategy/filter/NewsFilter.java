package com.trader.strategy.filter;

import lombok.extern.slf4j.Slf4j;

/**
 * High-impact news filter.
 *
 * STUB — always returns false (no news imminent).
 * Can be wired to ForexFactory / investing.com calendar API in a future iteration.
 *
 * Strategy: skip trade if a red-impact event is scheduled within the next 30 minutes.
 */
@Slf4j
public final class NewsFilter {

    private NewsFilter() {}

    /**
     * @param epochSeconds  current candle close timestamp
     * @return true if a red-impact news event is imminent (within 30 min)
     */
    public static boolean isRedNewsImminent(long epochSeconds) {
        // TODO: integrate with news calendar API (ForexFactory / investing.com)
        log.debug("NewsFilter is a stub — skipping news check (always CLEAR)");
        return false;
    }
}
