package com.trader.executor.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Enforces per-session and concurrent position limits.
 *
 * Rules:
 *   - Max 1 concurrent open position (default, configurable)
 *   - Max N trades per UTC calendar day (resets at midnight UTC)
 */
@Slf4j
@Component
public class RiskManager {

    @Value("${executor.max-concurrent-positions:1}")
    private int maxConcurrent;

    @Value("${executor.max-trades-per-day:4}")
    private int maxPerDay;

    private final AtomicInteger openCount    = new AtomicInteger(0);
    private final AtomicInteger dailyCount   = new AtomicInteger(0);
    private volatile LocalDate  currentDay   = LocalDate.now(ZoneOffset.UTC);

    /**
     * Returns true if opening another trade is allowed by risk rules.
     */
    public boolean canOpenTrade() {
        resetDailyCounterIfNeeded();
        boolean ok = openCount.get() < maxConcurrent && dailyCount.get() < maxPerDay;
        if (!ok) {
            log.info("Risk block — open={}/{} daily={}/{}", openCount.get(), maxConcurrent,
                    dailyCount.get(), maxPerDay);
        }
        return ok;
    }

    public void recordTradeOpened() {
        openCount.incrementAndGet();
        dailyCount.incrementAndGet();
        log.debug("Trade opened — open={} daily={}", openCount.get(), dailyCount.get());
    }

    public void recordTradeClosed() {
        openCount.decrementAndGet();
        log.debug("Trade closed — open={} daily={}", openCount.get(), dailyCount.get());
    }

    public int getOpenCount()  { return openCount.get(); }
    public int getDailyCount() { return dailyCount.get(); }

    private void resetDailyCounterIfNeeded() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (!today.equals(currentDay)) {
            log.info("New UTC day — resetting daily trade counter (was {})", dailyCount.get());
            currentDay = today;
            dailyCount.set(0);
        }
    }
}
