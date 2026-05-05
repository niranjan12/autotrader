package com.trader.strategy.indicator;

/**
 * Moving average types supported by the STEMA indicator.
 * Matches the options in the Pine Script source.
 */
public enum MaType {
    SMA,    // Simple Moving Average
    EMA,    // Exponential Moving Average
    WMA,    // Weighted Moving Average
    DEMA,   // Double EMA
    TMA,    // Triangular Moving Average
    VAR,    // Variable Index Dynamic Average (VIDYA)
    WWMA,   // Welles Wilder Moving Average
    ZLEMA,  // Zero-Lag EMA
    TSF,    // Time Series Forecast
    HULL,   // Hull Moving Average
    TILL    // Tillson T3
}
