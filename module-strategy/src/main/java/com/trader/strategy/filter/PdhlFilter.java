package com.trader.strategy.filter;

import com.trader.candle.model.Candle;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Previous Day High / Low filter.
 *
 * Groups candles by UTC calendar day, computes the previous day's highest high
 * and lowest low, then checks if the current price is within proximityPoints of
 * either level (= higher-confidence key level zone).
 */
public final class PdhlFilter {

    private PdhlFilter() {}

    /**
     * @param candles          candle history (at least 2 days worth recommended)
     * @param proximityPoints  distance in price points to consider "near" a level (e.g. 10.0)
     * @return PdhlResult with PDH, PDL, and proximity flags
     */
    public static PdhlResult analyse(List<Candle> candles, double proximityPoints) {
        if (candles == null || candles.size() < 2) return PdhlResult.unknown();

        Candle latest = candles.get(candles.size() - 1);
        LocalDate today = toDate(latest.getTimestamp());

        // Group candles by UTC day
        Map<LocalDate, double[]> dayHighLow = new TreeMap<>();
        for (Candle c : candles) {
            LocalDate day = toDate(c.getTimestamp());
            dayHighLow.compute(day, (d, hl) -> {
                if (hl == null) return new double[]{c.getHigh(), c.getLow()};
                hl[0] = Math.max(hl[0], c.getHigh());
                hl[1] = Math.min(hl[1], c.getLow());
                return hl;
            });
        }

        // Find the most recent completed day before today
        LocalDate prevDay = null;
        for (LocalDate d : dayHighLow.keySet()) {
            if (d.isBefore(today)) prevDay = d;
        }

        if (prevDay == null) return PdhlResult.unknown();

        double[] hl       = dayHighLow.get(prevDay);
        double   pdh      = hl[0];
        double   pdl      = hl[1];
        double   price    = latest.getClose();
        boolean  nearPdh  = Math.abs(price - pdh) <= proximityPoints;
        boolean  nearPdl  = Math.abs(price - pdl) <= proximityPoints;

        String note;
        if (nearPdh && nearPdl) {
            note = String.format("Near PDH (%.2f) AND PDL (%.2f) — compressed zone", pdh, pdl);
        } else if (nearPdh) {
            note = String.format("Near PDH (%.2f) — higher confidence SHORT area", pdh);
        } else if (nearPdl) {
            note = String.format("Near PDL (%.2f) — higher confidence LONG area", pdl);
        } else {
            note = String.format("PDH=%.2f  PDL=%.2f  (price not near key levels)", pdh, pdl);
        }

        return new PdhlResult(pdh, pdl, nearPdh, nearPdl, note);
    }

    private static LocalDate toDate(long epochSeconds) {
        return Instant.ofEpochSecond(epochSeconds).atZone(ZoneOffset.UTC).toLocalDate();
    }
}
