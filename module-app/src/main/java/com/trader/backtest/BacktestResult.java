package com.trader.backtest;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * Aggregated statistics from a completed backtest run.
 */
@Data
@Builder
public class BacktestResult {

    private final List<BacktestTrade> trades;
    private final int    totalTrades;
    private final int    wins;
    private final int    losses;
    private final int    breakevens;
    private final double winRate;           // percentage 0–100
    private final double totalPnlPoints;
    private final double maxDrawdownPoints; // largest peak-to-trough in points (positive number)
    private final double profitFactor;      // sumWins / abs(sumLosses), 0 if no losses

    public static BacktestResult compute(List<BacktestTrade> trades) {
        int wins = 0, losses = 0, breakevens = 0;
        double totalPnl = 0;
        double sumWins = 0, sumLosses = 0;

        // Drawdown tracking
        double equity = 0, peak = 0, maxDrawdown = 0;

        for (BacktestTrade t : trades) {
            totalPnl += t.getPnlPoints();
            equity   += t.getPnlPoints();

            if ("WIN".equals(t.getOutcome())) {
                wins++;
                sumWins += t.getPnlPoints();
            } else if ("LOSS".equals(t.getOutcome())) {
                losses++;
                sumLosses += Math.abs(t.getPnlPoints());
            } else {
                breakevens++;
            }

            if (equity > peak) peak = equity;
            double drawdown = peak - equity;
            if (drawdown > maxDrawdown) maxDrawdown = drawdown;
        }

        int total    = trades.size();
        double wr    = total > 0 ? (wins * 100.0 / total) : 0;
        double pf    = sumLosses > 0 ? sumWins / sumLosses : (sumWins > 0 ? Double.MAX_VALUE : 0);

        return BacktestResult.builder()
                .trades(trades)
                .totalTrades(total)
                .wins(wins)
                .losses(losses)
                .breakevens(breakevens)
                .winRate(wr)
                .totalPnlPoints(totalPnl)
                .maxDrawdownPoints(maxDrawdown)
                .profitFactor(pf)
                .build();
    }
}
