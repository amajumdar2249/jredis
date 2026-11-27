package com.jredis.protocol;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class RespSerializerTest {

    @Test
    @DisplayName("Serialize primitive RESP types")
    void testSerializationPrimitives() {
        assertEquals("+OK\r\n", new String(RespSerializer.serialize(RespValue.ok()), StandardCharsets.UTF_8));
        assertEquals("+PONG\r\n", new String(RespSerializer.serialize(RespValue.pong()), StandardCharsets.UTF_8));
        assertEquals("-ERR bad command\r\n", new String(RespSerializer.serialize(RespValue.error("ERR bad command")), StandardCharsets.UTF_8));
        assertEquals(":12345\r\n", new String(RespSerializer.serialize(RespValue.integer(12345)), StandardCharsets.UTF_8));
        assertEquals("$4\r\ntest\r\n", new String(RespSerializer.serialize(RespValue.bulkString("test")), StandardCharsets.UTF_8));
        assertEquals("$-1\r\n", new String(RespSerializer.serialize(RespValue.nullBulkString()), StandardCharsets.UTF_8));
        assertEquals("*0\r\n", new String(RespSerializer.serialize(RespValue.emptyArray()), StandardCharsets.UTF_8));
        assertEquals("*-1\r\n", new String(RespSerializer.serialize(RespValue.nullArray()), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Serialize arrays and roundtrip verification")
    void testArraySerializationAndRoundtrip() {
        RespValue original = RespValue.array(
                RespValue.bulkString("ECHO"),
                RespValue.bulkString("Hello World"),
                RespValue.integer(42),
                RespValue.nullBulkString()
        );

        byte[] serialized = RespSerializer.serialize(original);
        ByteBuffer buf = ByteBuffer.wrap(serialized);
        RespValue parsed = RespParser.parse(buf);

        assertNotNull(parsed);
        assertEquals(RespType.ARRAY, parsed.getType());
        List<RespValue> items = parsed.asArray();
        assertEquals(4, items.size());
        assertEquals("ECHO", items.get(0).asString());
        assertEquals("Hello World", items.get(1).asString());
        assertEquals(42L, items.get(2).asLong());
        assertTrue(items.get(3).isNull());
    }

    @Test
    @DisplayName("Simple strings and errors strip CR/LF to protect RESP line framing")
    void testLineFramingProtection() {
        String err = new String(RespSerializer.serialize(RespValue.error("ERR bad\r\ninjected")), StandardCharsets.UTF_8);
        assertEquals("-ERR bad  injected\r\n", err);

        String simple = new String(RespSerializer.serialize(RespValue.simpleString("OK\r\n+EVIL")), StandardCharsets.UTF_8);
        assertEquals("+OK  +EVIL\r\n", simple);
    }
}
