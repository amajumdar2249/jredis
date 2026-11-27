package com.jredis.protocol;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class RespParserTest {

    @Test
    @DisplayName("Parse simple strings")
    void testSimpleString() {
        ByteBuffer buf = ByteBuffer.wrap("+OK\r\n+PONG\r\n".getBytes(StandardCharsets.UTF_8));
        RespValue val1 = RespParser.parse(buf);
        assertNotNull(val1);
        assertEquals(RespType.SIMPLE_STRING, val1.getType());
        assertEquals("OK", val1.asString());

        RespValue val2 = RespParser.parse(buf);
        assertNotNull(val2);
        assertEquals(RespType.SIMPLE_STRING, val2.getType());
        assertEquals("PONG", val2.asString());
    }

    @Test
    @DisplayName("Parse error strings")
    void testError() {
        ByteBuffer buf = ByteBuffer.wrap("-ERR unknown command\r\n".getBytes(StandardCharsets.UTF_8));
        RespValue val = RespParser.parse(buf);
        assertNotNull(val);
        assertEquals(RespType.ERROR, val.getType());
        assertEquals("ERR unknown command", val.asString());
    }

    @Test
    @DisplayName("Parse integers")
    void testInteger() {
        ByteBuffer buf = ByteBuffer.wrap(":1000\r\n:0\r\n:-42\r\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(1000L, RespParser.parse(buf).asLong());
        assertEquals(0L, RespParser.parse(buf).asLong());
        assertEquals(-42L, RespParser.parse(buf).asLong());
    }

    @Test
    @DisplayName("Parse bulk strings")
    void testBulkString() {
        ByteBuffer buf = ByteBuffer.wrap("$6\r\nfoobar\r\n$0\r\n\r\n$-1\r\n".getBytes(StandardCharsets.UTF_8));

        RespValue val1 = RespParser.parse(buf);
        assertNotNull(val1);
        assertEquals("foobar", val1.asString());
        assertEquals(6, val1.asBytes().length);

        RespValue val2 = RespParser.parse(buf);
        assertNotNull(val2);
        assertEquals("", val2.asString());
        assertEquals(0, val2.asBytes().length);

        RespValue val3 = RespParser.parse(buf);
        assertNotNull(val3);
        assertTrue(val3.isNull());
    }

    @Test
    @DisplayName("Parse arrays and nested structures")
    void testArray() {
        String raw = "*2\r\n$3\r\nfoo\r\n$3\r\nbar\r\n*0\r\n*-1\r\n";
        ByteBuffer buf = ByteBuffer.wrap(raw.getBytes(StandardCharsets.UTF_8));

        RespValue val1 = RespParser.parse(buf);
        assertNotNull(val1);
        assertEquals(RespType.ARRAY, val1.getType());
        List<RespValue> items = val1.asArray();
        assertEquals(2, items.size());
        assertEquals("foo", items.get(0).asString());
        assertEquals("bar", items.get(1).asString());

        RespValue val2 = RespParser.parse(buf);
        assertNotNull(val2);
        assertEquals(0, val2.asArray().size());

        RespValue val3 = RespParser.parse(buf);
        assertNotNull(val3);
        assertTrue(val3.isNull());
    }

    @Test
    @DisplayName("Streaming partial packet parsing")
    void testPartialPacket() {
        ByteBuffer buf = ByteBuffer.allocate(100);
        buf.put("*2\r\n$3\r\nfo".getBytes(StandardCharsets.UTF_8));
        buf.flip();

        // Incomplete: should return null and reset buffer position
        assertNull(RespParser.parse(buf));
        assertEquals(0, buf.position());

        // Append remaining bytes
        buf.compact();
        buf.put("o\r\n$3\r\nbar\r\n".getBytes(StandardCharsets.UTF_8));
        buf.flip();

        RespValue val = RespParser.parse(buf);
        assertNotNull(val);
        assertEquals(2, val.asArray().size());
        assertEquals("foo", val.asArray().get(0).asString());
        assertEquals("bar", val.asArray().get(1).asString());
    }

    @Test
    @DisplayName("Inline commands parsing")
    void testInlineCommand() {
        ByteBuffer buf = ByteBuffer.wrap("PING\r\nSET mykey \"hello world\"\r\n".getBytes(StandardCharsets.UTF_8));

        RespValue val1 = RespParser.parse(buf);
        assertNotNull(val1);
        assertEquals(RespType.ARRAY, val1.getType());
        assertEquals("PING", val1.asArray().get(0).asString());

        RespValue val2 = RespParser.parse(buf);
        assertNotNull(val2);
        assertEquals(3, val2.asArray().size());
        assertEquals("SET", val2.asArray().get(0).asString());
        assertEquals("mykey", val2.asArray().get(1).asString());
        assertEquals("hello world", val2.asArray().get(2).asString());
    }

    @Test
    @DisplayName("Split-at-every-byte streaming parser verification")
    void testSplitAtEveryByte() {
        byte[] fullCommand = "*3\r\n$3\r\nSET\r\n$5\r\nmykey\r\n$5\r\nvalue\r\n".getBytes(StandardCharsets.UTF_8);

        // Test every split point from 1 to length - 1
        for (int split = 1; split < fullCommand.length; split++) {
            ByteBuffer buf = ByteBuffer.allocate(fullCommand.length * 2);
            buf.put(fullCommand, 0, split);
            buf.flip();

            // Incomplete slice must return null and reset position to 0
            assertNull(RespParser.parse(buf), "Split at byte " + split + " should return null");
            assertEquals(0, buf.position(), "Position should reset to 0 at split " + split);

            // Add remaining bytes
            buf.compact();
            buf.put(fullCommand, split, fullCommand.length - split);
            buf.flip();

            RespValue result = RespParser.parse(buf);
            assertNotNull(result, "Should parse successfully after receiving all bytes");
            assertEquals(RespType.ARRAY, result.getType());
            assertEquals(3, result.asArray().size());
            assertEquals("SET", result.asArray().get(0).asString());
            assertEquals("mykey", result.asArray().get(1).asString());
            assertEquals("value", result.asArray().get(2).asString());
        }

        // Also test feeding 1 byte at a time
        ByteBuffer oneByteBuf = ByteBuffer.allocate(fullCommand.length + 10);
        for (int i = 0; i < fullCommand.length - 1; i++) {
            oneByteBuf.put(fullCommand[i]);
            oneByteBuf.flip();
            assertNull(RespParser.parse(oneByteBuf), "Prefix up to byte " + i + " must return null");
            oneByteBuf.compact();
        }
        oneByteBuf.put(fullCommand[fullCommand.length - 1]);
        oneByteBuf.flip();
        RespValue finalResult = RespParser.parse(oneByteBuf);
        assertNotNull(finalResult);
        assertEquals(3, finalResult.asArray().size());
    }

    @Test
    @DisplayName("Oversized, negative length, and protocol error protections")
    void testOversizedAndNegativeLengths() {
        // Negative bulk length other than -1
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("$-2\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Negative array count other than -1
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("*-3\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Bulk length exceeding max limit (512 MB)
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("$600000000\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Multibulk count exceeding max limit (1,048,576)
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("*2000000\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Non-numeric bulk length
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("$invalid\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Non-numeric array count
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("*foo\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Oversized inline command line exceeding 64 KB
        assertThrows(RespParser.ProtocolException.class, () -> {
            byte[] huge = new byte[70 * 1024];
            java.util.Arrays.fill(huge, (byte) 'A');
            ByteBuffer buf = ByteBuffer.wrap(huge);
            RespParser.parse(buf);
        });
    }

    @Test
    @DisplayName("Cross-protocol protection against HTTP requests")
    void testCrossProtocolProtection() {
        // POST request
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("POST / HTTP/1.1\r\nHost: example.com\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Line containing Host:
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("Host: 127.0.0.1:6379\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        // Full HTTP GET request stream
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("GET / HTTP/1.1\r\nHost: 127.0.0.1:6379\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            while (buf.hasRemaining()) {
                RespValue parsed = RespParser.parse(buf);
                if (parsed == null) break;
            }
        });

        // Lowercase post request and lowercase host
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("  post /submit HTTP/1.1\r\nhost: evil.com\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("host: evil.com\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });
    }

    @Test
    @DisplayName("Unbalanced quotes in inline commands trigger ProtocolException")
    void testUnbalancedQuotes() {
        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("SET key \"unclosed string\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });

        assertThrows(RespParser.ProtocolException.class, () -> {
            ByteBuffer buf = ByteBuffer.wrap("SET key 'single unclosed\r\n".getBytes(StandardCharsets.UTF_8));
            RespParser.parse(buf);
        });
    }

    @Test
    @DisplayName("Inline parser preserves empty quoted string tokens")
    void testInlineEmptyQuotedToken() {
        ByteBuffer buf = ByteBuffer.wrap("SET emptyKey \"\"\r\n".getBytes(StandardCharsets.UTF_8));
        RespValue val = RespParser.parse(buf);
        assertNotNull(val);
        assertEquals(3, val.asArray().size());
        assertEquals("SET", val.asArray().get(0).asString());
        assertEquals("emptyKey", val.asArray().get(1).asString());
        assertEquals("", val.asArray().get(2).asString());
    }

    @Test
    @DisplayName("Deeply nested arrays reject with ProtocolException instead of StackOverflowError")
    void testDeeplyNestedArrayDepthLimit() {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 8000; i++) {
            deep.append("*1\r\n");
        }
        deep.append("$4\r\nPING\r\n");
        ByteBuffer deepBuf = ByteBuffer.wrap(deep.toString().getBytes(StandardCharsets.US_ASCII));
        RespParser.ProtocolException ex = assertThrows(RespParser.ProtocolException.class, () -> RespParser.parse(deepBuf));
        assertTrue(ex.getMessage().contains("nesting depth"));

        // Shallow nested array within limit still parses
        ByteBuffer okBuf = ByteBuffer.wrap("*1\r\n*1\r\n$4\r\nPING\r\n".getBytes(StandardCharsets.US_ASCII));
        RespValue nested = RespParser.parse(okBuf);
        assertNotNull(nested);
        assertEquals("PING", nested.asArray().get(0).asArray().get(0).asString());
    }
}
