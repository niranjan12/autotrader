package com.trader.candle.model;

import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * A single OHLCV candle bar.
 */
@Data
@Builder
public class Candle {

    private static final DateTimeFormatter FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);

    /** TradingView symbol (e.g. "VANTAGEMARKETS:XAUUSD") */
    private String symbol;

    /** Timeframe this candle belongs to */
    private Timeframe timeframe;

    /** Unix epoch seconds */
    private long timestamp;

    private double open;
    private double high;
    private double low;
    private double close;
    private double volume;

    /** true = this is the currently forming (live) bar; false = historical/closed bar */
    private boolean live;

    /** Returns the candle's timestamp as a UTC datetime string */
    public String getDateTimeUtc() {
        return FMT.format(Instant.ofEpochSecond(timestamp));
    }

    /** Returns candle body size (|close - open|) */
    public double bodySize() {
        return Math.abs(close - open);
    }

    /** Returns total wick range (high - low) */
    public double range() {
        return high - low;
    }

    /** Returns true if this is a bullish (green) candle */
    public boolean isBullish() {
        return close >= open;
    }

    @Override
    public String toString() {
        return String.format("[%s %s] O=%.2f H=%.2f L=%.2f C=%.2f V=%.0f%s",
                getDateTimeUtc(), timeframe != null ? timeframe.tvCode : "?",
                open, high, low, close, volume, live ? " (live)" : "");
    }
}
