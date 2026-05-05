package com.trader.candle.controller;

import com.trader.candle.model.Candle;
import com.trader.candle.model.Timeframe;
import com.trader.candle.service.CandleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * REST API for candle data.
 *
 * GET  /api/candles/historical?symbol=VANTAGEMARKETS:XAUUSD&timeframe=5&count=300
 * GET  /api/candles/latest?symbol=VANTAGEMARKETS:XAUUSD&timeframe=1
 * GET  /api/candles/cached?symbol=VANTAGEMARKETS:XAUUSD&timeframe=5
 * GET  /api/candles/timeframes
 * POST /api/candles/stream/start   { symbol, timeframe, historyCount }
 * POST /api/candles/stream/stop/{key}
 */
@Slf4j
@RestController
@RequestMapping("/api/candles")
@RequiredArgsConstructor
public class CandleController {

    private final CandleService candleService;

    @GetMapping("/historical")
    public ResponseEntity<List<Candle>> getHistorical(
            @RequestParam String symbol,
            @RequestParam(defaultValue = "5") String timeframe,
            @RequestParam(defaultValue = "300") int count) {

        log.info("REST: historical candles — symbol={} tf={} count={}", symbol, timeframe, count);
        List<Candle> candles = candleService.getHistorical(symbol, timeframe, count);
        return candles.isEmpty() ? ResponseEntity.noContent().build() : ResponseEntity.ok(candles);
    }

    @GetMapping("/latest")
    public ResponseEntity<Candle> getLatest(
            @RequestParam String symbol,
            @RequestParam(defaultValue = "5") String timeframe) {

        log.info("REST: latest candle — symbol={} tf={}", symbol, timeframe);
        Optional<Candle> candle = candleService.getLatest(symbol, timeframe);
        return candle.map(ResponseEntity::ok).orElse(ResponseEntity.noContent().build());
    }

    @GetMapping("/cached")
    public ResponseEntity<List<Candle>> getCached(
            @RequestParam String symbol,
            @RequestParam(defaultValue = "5") String timeframe) {

        List<Candle> candles = candleService.getCached(symbol, Timeframe.from(timeframe));
        return candles.isEmpty() ? ResponseEntity.noContent().build() : ResponseEntity.ok(candles);
    }

    @PostMapping("/stream/start")
    public ResponseEntity<Map<String, String>> startStream(
            @RequestBody Map<String, Object> body) {

        String symbol      = (String) body.getOrDefault("symbol",      "VANTAGEMARKETS:XAUUSD");
        String timeframe   = (String) body.getOrDefault("timeframe",   "5");
        int    historyCount = (int)   body.getOrDefault("historyCount", 300);

        log.info("REST: start stream — symbol={} tf={} history={}", symbol, timeframe, historyCount);

        String streamKey = candleService.streamLive(
                symbol, timeframe, historyCount,
                candle -> log.info("LIVE >> {}", candle));

        return ResponseEntity.ok(Map.of(
                "status",    "started",
                "streamKey", streamKey,
                "symbol",    symbol,
                "timeframe", timeframe));
    }

    @PostMapping("/stream/stop/{key}")
    public ResponseEntity<Map<String, String>> stopStream(@PathVariable String key) {
        candleService.stopStream(key);
        return ResponseEntity.ok(Map.of("status", "stopped", "key", key));
    }

    @GetMapping("/timeframes")
    public ResponseEntity<List<Map<String, String>>> getTimeframes() {
        List<Map<String, String>> result = new java.util.ArrayList<>();
        for (Timeframe tf : Timeframe.values()) {
            result.add(Map.of("key", tf.name(), "tvCode", tf.tvCode, "label", tf.label));
        }
        return ResponseEntity.ok(result);
    }
}
