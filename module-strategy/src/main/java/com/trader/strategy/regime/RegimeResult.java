package com.trader.strategy.regime;

import lombok.Builder;
import lombok.Data;

/**
 * Output of the RegimeDetector.
 * Contains the detected regime plus the reasoning behind it.
 */
@Data
@Builder
public class RegimeResult {

    private final MarketRegime regime;

    /** Human-readable explanation of why this regime was detected */
    private final String reason;

    /** Consecutive higher highs count (positive) or lower lows count (negative) */
    private final int swingCount;

    /** Average candle range over the lookback period */
    private final double avgRange;

    /** Current candle range relative to average (1.0 = normal, 2.0 = twice normal) */
    private final double volatilityRatio;

    /** True if current time is within a tradeable session (London / NY) */
    private final boolean inSession;

    @Override
    public String toString() {
        return String.format("RegimeResult{regime=%s, reason='%s', volatility=%.2fx, inSession=%s}",
                regime, reason, volatilityRatio, inSession);
    }
}
