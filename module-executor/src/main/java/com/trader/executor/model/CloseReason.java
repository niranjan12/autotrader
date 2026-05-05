package com.trader.executor.model;

public enum CloseReason {
    SL_HIT,        // Stop loss triggered
    TP_HIT,        // Take profit triggered
    EMA_EXIT,      // Price closed back through EMA — trend invalidated
    SIGNAL_FLIP,   // Opposite signal (reserved for future use)
    MANUAL         // Manually closed
}
