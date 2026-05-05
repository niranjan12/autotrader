package com.trader.db.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Represents a single trade entry in the trade journal.
 * Maps to the trade_log MySQL table.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("trade_log")
public class TradeRecord {

    @Id
    private Long id;

    @Column("trade_date")
    private LocalDate tradeDate;

    @Column("open_time")
    private LocalDateTime openTime;

    @Column("close_time")
    private LocalDateTime closeTime;

    @Column("symbol")
    private String symbol;

    /** PAPER or LIVE */
    @Column("mode")
    private String mode;

    /** LONG or SHORT */
    @Column("direction")
    private String direction;

    @Column("strategy")
    private String strategy;

    @Column("entry_price")
    private double entryPrice;

    @Column("stop_loss")
    private double stopLoss;

    @Column("take_profit")
    private double takeProfit;

    @Column("exit_price")
    private double exitPrice;

    @Column("rr_ratio")
    private double rrRatio;

    /** Exit - Entry (LONG) or Entry - Exit (SHORT). Positive = profit. */
    @Column("pnl_points")
    private double pnlPoints;

    /** P&L in USD — requires lot size (stub: same as pnl_points until executor provides lot info) */
    @Column("pnl_usd")
    private double pnlUsd;

    /** OPEN, WIN, LOSS, BREAKEVEN */
    @Column("outcome")
    private String outcome;

    @Column("session")
    private String session;

    @Column("regime")
    private String regime;

    @Column("reason")
    private String reason;

    @Column("notes")
    private String notes;

    @Column("created_at")
    private LocalDateTime createdAt;
}
