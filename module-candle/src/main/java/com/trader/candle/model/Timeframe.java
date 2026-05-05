package com.trader.candle.model;

/**
 * TradingView resolution codes.
 * Maps clean names to the exact string TradingView expects in create_series.
 */
public enum Timeframe {

    M1  ("1",   "1 Minute"),
    M3  ("3",   "3 Minutes"),
    M5  ("5",   "5 Minutes"),
    M10 ("10",  "10 Minutes"),
    M15 ("15",  "15 Minutes"),
    M30 ("30",  "30 Minutes"),
    H1  ("60",  "1 Hour"),
    H2  ("120", "2 Hours"),
    H4  ("240", "4 Hours"),
    D1  ("1D",  "1 Day"),
    W1  ("1W",  "1 Week"),
    MN  ("1M",  "1 Month");

    /** The resolution string TradingView's WebSocket API expects */
    public final String tvCode;
    public final String label;

    Timeframe(String tvCode, String label) {
        this.tvCode = tvCode;
        this.label  = label;
    }

    /** Parse from user-friendly strings: "1", "5", "10", "15", "1h", "4h", "1d" etc. */
    public static Timeframe from(String input) {
        if (input == null) throw new IllegalArgumentException("Timeframe cannot be null");
        return switch (input.toUpperCase().trim()) {
            case "1",  "1M",  "1MIN",  "M1"  -> M1;
            case "3",  "3M",  "3MIN",  "M3"  -> M3;
            case "5",  "5M",  "5MIN",  "M5"  -> M5;
            case "10", "10M", "10MIN", "M10" -> M10;
            case "15", "15M", "15MIN", "M15" -> M15;
            case "30", "30M", "30MIN", "M30" -> M30;
            case "60", "1H",  "H1"           -> H1;
            case "120","2H",  "H2"           -> H2;
            case "240","4H",  "H4"           -> H4;
            case "1D", "D",   "D1",  "DAY"   -> D1;
            case "1W", "W",   "W1",  "WEEK"  -> W1;
            case "1MN","MN",  "MONTH"        -> MN;
            default -> throw new IllegalArgumentException("Unknown timeframe: " + input);
        };
    }

    @Override
    public String toString() { return label + " (" + tvCode + ")"; }
}
