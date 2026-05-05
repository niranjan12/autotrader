package com.trader.db.report;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Triggers the Excel trade journal update once per day.
 *
 * Default schedule: 18:00 UTC (after NY session closes).
 * Override via: report.excel.schedule=0 0 18 * * *
 *
 * The report can also be generated on-demand via --mode=report.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyReportScheduler {

    private final ExcelReportWriter reportWriter;

    @Scheduled(cron = "${report.excel.schedule:0 0 18 * * *}", zone = "UTC")
    public void runDailyReport() {
        log.info("Daily report job triggered at {}", LocalDateTime.now(ZoneOffset.UTC));
        System.out.println("\n[SCHEDULER] Generating daily trade journal...");
        reportWriter.generateReport();
    }
}
