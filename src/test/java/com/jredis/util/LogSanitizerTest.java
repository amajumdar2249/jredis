package com.jredis.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class LogSanitizerTest {

    @Test
    @DisplayName("Sanitizes control characters, CRLF, ANSI escapes, and long payloads")
    void testSanitize() {
        assertEquals("<null>", LogSanitizer.sanitize(null));
        assertEquals("hello_world__test", LogSanitizer.sanitize("hello\nworld\r\ttest"));
        assertEquals("ansi_[31mred", LogSanitizer.sanitize("ansi\u001B[31mred"));
        assertEquals("del_char", LogSanitizer.sanitize("del\u007Fchar"));

        String longInput = "x".repeat(300);
        String sanitized = LogSanitizer.sanitize(longInput);
        assertEquals(259, sanitized.length());
        assertTrue(sanitized.endsWith("..."));
    }
}
