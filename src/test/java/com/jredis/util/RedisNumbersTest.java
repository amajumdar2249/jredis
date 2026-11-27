package com.jredis.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class RedisNumbersTest {

    @Test
    @DisplayName("Valid strict longs and boundary values parse accurately")
    void testValidStrictLongs() {
        assertEquals(0L, RedisNumbers.parseStrictLong("0"));
        assertEquals(1L, RedisNumbers.parseStrictLong("1"));
        assertEquals(-1L, RedisNumbers.parseStrictLong("-1"));
        assertEquals(42L, RedisNumbers.parseStrictLong("42"));
        assertEquals(-999L, RedisNumbers.parseStrictLong("-999"));
        assertEquals(Long.MAX_VALUE, RedisNumbers.parseStrictLong(Long.toString(Long.MAX_VALUE)));
        assertEquals(Long.MIN_VALUE, RedisNumbers.parseStrictLong(Long.toString(Long.MIN_VALUE)));
    }

    @Test
    @DisplayName("Rejects leading plus, whitespace, leading zeros, negative zero, decimals, and non-ASCII digits")
    void testInvalidStrictLongs() {
        String[] invalidInputs = {
                null, "", "-", "+", "+1", "+0",
                " 1", "1 ", " 1 ", "\t5",
                "00", "01", "-0", "-01",
                "1.0", "1e5", "12abc", "abc",
                "9223372036854775808",
                "-9223372036854775809",
                "\u0665" // Arabic-Indic digit 5 accepted by Long.parseLong
        };

        for (String bad : invalidInputs) {
            assertThrows(NumberFormatException.class,
                    () -> RedisNumbers.parseStrictLong(bad),
                    "Should reject strict long input: " + bad);
        }
    }

    @Test
    @DisplayName("Strict int enforces 32-bit bounds")
    void testStrictIntBounds() {
        assertEquals(Integer.MAX_VALUE, RedisNumbers.parseStrictInt(Integer.toString(Integer.MAX_VALUE)));
        assertEquals(Integer.MIN_VALUE, RedisNumbers.parseStrictInt(Integer.toString(Integer.MIN_VALUE)));

        assertThrows(NumberFormatException.class,
                () -> RedisNumbers.parseStrictInt(Long.toString((long) Integer.MAX_VALUE + 1L)));
        assertThrows(NumberFormatException.class,
                () -> RedisNumbers.parseStrictInt(Long.toString((long) Integer.MIN_VALUE - 1L)));
    }
}
