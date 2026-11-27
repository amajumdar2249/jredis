package com.jredis.util;

/**
 * Sanitizes untrusted client-supplied values before writing to logs
 * to prevent CRLF log injection, ANSI terminal escape injection, and log flooding.
 */
public final class LogSanitizer {

    private static final int MAX_LOG_LEN = 256;

    private LogSanitizer() {
    }

    public static String sanitize(String input) {
        if (input == null) {
            return "<null>";
        }
        int limit = Math.min(input.length(), MAX_LOG_LEN);
        StringBuilder sb = new StringBuilder(limit + 8);
        for (int i = 0; i < limit; i++) {
            char c = input.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        if (input.length() > MAX_LOG_LEN) {
            sb.append("...");
        }
        return sb.toString();
    }
}
