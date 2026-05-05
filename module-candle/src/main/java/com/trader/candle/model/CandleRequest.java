package com.trader.candle.model;

import lombok.Builder;
import lombok.Data;

/**
 * Value object describing what candles to fetch from TradingView.
 */
@Data
@Builder
public class CandleRequest {

    /** TradingView symbol (e.g. "VANTAGEMARKETS:XAUUSD") */
    private String symbol;

    /** Candle timeframe */
    private Timeframe timeframe;

    /** Number of historical bars to load */
    private int historyCount;

    /** If true, keep the WebSocket open after history is loaded for live updates */
    private boolean streamLive;
}
