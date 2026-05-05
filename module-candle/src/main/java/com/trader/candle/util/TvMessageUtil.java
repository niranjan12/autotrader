package com.trader.candle.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handles TradingView's custom WebSocket framing protocol.
 *
 * Every message is wrapped as:  ~m~<length>~m~<payload>
 * Multiple messages can be concatenated in a single WebSocket frame.
 *
 * Heartbeat messages look like: ~m~3~m~~h~1
 */
@Slf4j
public class TvMessageUtil {

    private static final String SEPARATOR = "~m~";
    private static final Pattern FRAME_PATTERN =
            Pattern.compile("~m~(\\d+)~m~");
    private static final Pattern HEARTBEAT_PATTERN =
            Pattern.compile("~h~(\\d+)");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Wrap a JSON payload in TradingView's frame format */
    public static String wrap(String payload) {
        return SEPARATOR + payload.length() + SEPARATOR + payload;
    }

    /** Build a TradingView protocol message from method + params */
    public static String buildMessage(String method, Object... params) {
        try {
            List<Object> paramList = new ArrayList<>();
            for (Object p : params) paramList.add(p);

            var msg = new java.util.LinkedHashMap<String, Object>();
            msg.put("m", method);
            msg.put("p", paramList);

            String json = MAPPER.writeValueAsString(msg);
            return wrap(json);
        } catch (Exception e) {
            throw new RuntimeException("Failed to build TV message: " + method, e);
        }
    }

    /** Check if a raw frame is a heartbeat */
    public static boolean isHeartbeat(String raw) {
        return HEARTBEAT_PATTERN.matcher(raw).find();
    }

    /** Build heartbeat response — echo back what server sent */
    public static String heartbeatResponse(String serverHeartbeat) {
        Matcher m = HEARTBEAT_PATTERN.matcher(serverHeartbeat);
        if (m.find()) {
            String hbPayload = "~h~" + m.group(1);
            return wrap(hbPayload);
        }
        return wrap("~h~0");
    }

    /**
     * Extract all JSON payloads from a potentially multi-message raw frame.
     * Returns only messages that are valid JSON objects (skips heartbeats).
     */
    public static List<String> extractPayloads(String raw) {
        List<String> payloads = new ArrayList<>();
        Matcher m = FRAME_PATTERN.matcher(raw);

        while (m.find()) {
            int len   = Integer.parseInt(m.group(1));
            int start = m.end();
            int end   = start + len;

            if (end > raw.length()) {
                log.warn("Frame truncated, expected {} bytes from pos {}", len, start);
                break;
            }

            String payload = raw.substring(start, end);

            // Skip heartbeats — they are not JSON
            if (payload.startsWith("~h~")) continue;
            if (payload.startsWith("{") || payload.startsWith("[")) {
                payloads.add(payload);
            }
        }
        return payloads;
    }

    /** Generate a random session ID like TradingView does internally */
    public static String randomSessionId(String prefix) {
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder sb = new StringBuilder(prefix + "_");
        for (int i = 0; i < 12; i++) {
            sb.append(chars.charAt((int)(Math.random() * chars.length())));
        }
        return sb.toString();
    }
}
