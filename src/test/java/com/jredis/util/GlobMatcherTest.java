package com.jredis.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

public class GlobMatcherTest {

    @Test
    @DisplayName("Basic glob wildcards *, ?, character classes, and escapes")
    void testGlobMatching() {
        assertTrue(GlobMatcher.matches("*", "anything"));
        assertTrue(GlobMatcher.matches("*", ""));
        assertTrue(GlobMatcher.matches("h?llo", "hello"));
        assertTrue(GlobMatcher.matches("h?llo", "hallo"));
        assertFalse(GlobMatcher.matches("h?llo", "hllo"));
        assertTrue(GlobMatcher.matches("h*llo", "hllo"));
        assertTrue(GlobMatcher.matches("h*llo", "heeeello"));
        assertTrue(GlobMatcher.matches("h[ae]llo", "hello"));
        assertTrue(GlobMatcher.matches("h[ae]llo", "hallo"));
        assertFalse(GlobMatcher.matches("h[ae]llo", "hillo"));
        assertTrue(GlobMatcher.matches("h[^e]llo", "hallo"));
        assertFalse(GlobMatcher.matches("h[^e]llo", "hello"));
        assertTrue(GlobMatcher.matches("h[!e]llo", "hillo"));
        assertTrue(GlobMatcher.matches("h[a-e]llo", "hcllo"));
        assertFalse(GlobMatcher.matches("h[a-e]llo", "hzllo"));
        assertTrue(GlobMatcher.matches("user\\*1", "user*1"));
        assertFalse(GlobMatcher.matches("user\\*1", "user991"));
        assertTrue(GlobMatcher.matches("a\\?b", "a?b"));
        assertFalse(GlobMatcher.matches("a\\?b", "axb"));
        assertTrue(GlobMatcher.matches("a[\\]]b", "a]b"));
        assertTrue(GlobMatcher.matches("[]a]x", "]x"));
        assertTrue(GlobMatcher.matches("[abc", "[abc"));
        assertFalse(GlobMatcher.matches((String) null, "abc"));
        assertFalse(GlobMatcher.matches("*", (String) null));
    }

    @Test
    @DisplayName("Immune to exponential ReDoS backtracking on pathological patterns")
    void testReDoSImmunity() {
        String evilPattern = "a*a*a*a*a*a*a*a*a*a*a*a*a*a*a*a*a*a*a*a*b";
        String input = "a".repeat(1000);

        long start = System.nanoTime();
        boolean result = GlobMatcher.matches(evilPattern, input);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertFalse(result);
        assertTrue(elapsedMs < 200, "Iterative glob must finish quickly without ReDoS, took " + elapsedMs + "ms");
    }

    @Test
    @DisplayName("Step cap bounds worst-case execution and binary-safe keys work")
    void testStepLimitAndBinaryKeys() {
        byte[] binaryPattern = new byte[]{'k', 0, '*'};
        byte[] binaryKey = new byte[]{'k', 0, (byte) 0xFF, 12};
        assertTrue(GlobMatcher.matches(binaryPattern, binaryKey));

        // Exceeding tiny step cap returns false safely
        assertFalse(GlobMatcher.matches("*z".getBytes(StandardCharsets.US_ASCII),
                "aaaaaaaaaaaz".getBytes(StandardCharsets.US_ASCII), 5));

        // Character class scanning must also respect DEFAULT_MAX_STEPS to block event-loop ReDoS
        String hugeBracket = "*[" + "a".repeat(20_000) + "]b";
        String input = "a".repeat(200);
        long start = System.nanoTime();
        assertFalse(GlobMatcher.matches(hugeBracket, input));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertTrue(elapsedMs < 200, "Character class step guard must return quickly, took " + elapsedMs + "ms");
    }
}
