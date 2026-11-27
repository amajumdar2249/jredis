package com.jredis.util;

/**
 * Strict Redis-compatible integer parser matching Redis {@code string2ll} semantics.
 *
 * <p>Unlike {@link Long#parseLong(String)}, this parser rejects leading {@code '+'},
 * leading/trailing whitespace, leading zeros (except {@code "0"} itself), {@code "-0"},
 * decimals, trailing non-digit characters, and non-ASCII digits.
 */
public final class RedisNumbers {

    private RedisNumbers() {
    }

    /**
     * Parses a strict base-10 signed 64-bit integer matching Redis {@code string2ll}.
     *
     * @param s input string
     * @return parsed long value
     * @throws NumberFormatException if the input is not a strict base-10 integer or overflows {@code long}
     */
    public static long parseStrictLong(String s) {
        if (s == null || s.isEmpty()) {
            throw new NumberFormatException("Empty or null integer string");
        }

        int len = s.length();
        if (len == 1 && s.charAt(0) == '0') {
            return 0L;
        }

        boolean negative = s.charAt(0) == '-';
        int idx = negative ? 1 : 0;
        if (idx >= len) {
            throw new NumberFormatException("Invalid integer: " + s);
        }

        char firstDigit = s.charAt(idx);
        if (firstDigit < '1' || firstDigit > '9') {
            // Rejects "-0", "00", "01", "-01", "+1", whitespace, non-ASCII digits, etc.
            throw new NumberFormatException("Invalid integer: " + s);
        }

        long limit = negative ? Long.MIN_VALUE : -Long.MAX_VALUE;
        long multmin = limit / 10L;
        long acc = 0L;

        for (int i = idx; i < len; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException("Invalid integer character in: " + s);
            }
            int digit = c - '0';
            if (acc < multmin) {
                throw new NumberFormatException("Integer overflow: " + s);
            }
            acc *= 10L;
            if (acc < limit + digit) {
                throw new NumberFormatException("Integer overflow: " + s);
            }
            acc -= digit;
        }

        return negative ? acc : -acc;
    }

    /**
     * Parses a strict base-10 signed 32-bit integer.
     *
     * @param s input string
     * @return parsed int value
     * @throws NumberFormatException if the input is not a strict integer or overflows {@code int}
     */
    public static int parseStrictInt(String s) {
        long val = parseStrictLong(s);
        if (val < Integer.MIN_VALUE || val > Integer.MAX_VALUE) {
            throw new NumberFormatException("Integer out of 32-bit range: " + s);
        }
        return (int) val;
    }
}
