package com.trader;

import com.trader.cli.CliCommandHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.data.jdbc.JdbcRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;

/**
 * Entry point for the XAUUSD AutoTrader.
 *
 * Usage:
 *   java -jar autotrader.jar --mode=live
 *   java -jar autotrader.jar --mode=paper
 *   java -jar autotrader.jar --mode=backtest --timeframe=5 --count=500
 *   java -jar autotrader.jar --mode=candles  --timeframe=15 --count=100
 *   java -jar autotrader.jar --mode=auth-check
 *   java -jar autotrader.jar --mode=report   --date=today
 */
@Slf4j
@SpringBootApplication(
    scanBasePackages = "com.trader",
    exclude = {
        DataSourceAutoConfiguration.class,
        DataSourceTransactionManagerAutoConfiguration.class,
        JdbcRepositoriesAutoConfiguration.class
    }
)
@RequiredArgsConstructor
public class AutoTraderApplication implements ApplicationRunner {

    private final CliCommandHandler cli;

    public static void main(String[] args) {
        var app = new SpringApplication(AutoTraderApplication.class);
        app.setLogStartupInfo(false);
        try {
            app.run(args);
        } catch (Exception e) {
            // Unwrap Spring's wrapper exception to print only the root cause cleanly
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            System.err.println();
            System.err.println("[ERROR] " + root.getMessage());
            System.exit(1);
        }
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        String mode = args.getOptionValues("mode") != null
                ? args.getOptionValues("mode").get(0)
                : "help";

        cli.handle(mode, args);
    }
}
