package com.trader.db.repository;

import com.trader.db.entity.TradeRecord;
import org.springframework.data.jdbc.repository.query.Modifying;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TradeRepository extends CrudRepository<TradeRecord, Long> {

    /** All trades, newest first */
    @Query("SELECT * FROM trade_log ORDER BY trade_date DESC, open_time DESC")
    List<TradeRecord> findAllOrdered();

    /** Trades still open (no exit recorded yet) */
    @Query("SELECT * FROM trade_log WHERE outcome = 'OPEN' ORDER BY open_time")
    List<TradeRecord> findOpenTrades();

    /** All trades for a given mode (PAPER / LIVE), oldest first */
    @Query("SELECT * FROM trade_log WHERE mode = :mode ORDER BY trade_date, open_time")
    List<TradeRecord> findByMode(@Param("mode") String mode);

    /** Trades for a specific year-month and mode — used by the Excel report */
    @Query("""
            SELECT * FROM trade_log
            WHERE mode = :mode
              AND YEAR(trade_date)  = :year
              AND MONTH(trade_date) = :month
            ORDER BY trade_date, open_time
            """)
    List<TradeRecord> findByModeYearMonth(
            @Param("mode")  String mode,
            @Param("year")  int    year,
            @Param("month") int    month);

    /** Update a trade when it closes */
    @Modifying
    @Query("""
            UPDATE trade_log
            SET close_time  = :closeTime,
                exit_price  = :exitPrice,
                pnl_points  = :pnlPoints,
                pnl_usd     = :pnlUsd,
                outcome     = :outcome
            WHERE id = :id
            """)
    void updateExit(
            @Param("id")        Long          id,
            @Param("closeTime") LocalDateTime closeTime,
            @Param("exitPrice") double        exitPrice,
            @Param("pnlPoints") double        pnlPoints,
            @Param("pnlUsd")    double        pnlUsd,
            @Param("outcome")   String        outcome);

    /** Simple value type grouping mode + year + month. */
    class ModeYearMonth {
        private final String mode;
        private final int    yr;
        private final int    mo;

        public ModeYearMonth(String mode, int yr, int mo) {
            this.mode = mode;
            this.yr   = yr;
            this.mo   = mo;
        }

        public String getMode() { return mode; }
        public int    getYr()   { return yr;   }
        public int    getMo()   { return mo;   }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ModeYearMonth m)) return false;
            return yr == m.yr && mo == m.mo && mode.equals(m.mode);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(mode, yr, mo);
        }
    }
}
