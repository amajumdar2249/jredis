package com.jredis.commands;

import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class StringCommandsTest {
    private RedisDb db;
    private CommandRegistry registry;

    @BeforeEach
    void setUp() {
        db = new RedisDb();
        registry = new CommandRegistry();
    }

    private RespValue execute(String... tokens) {
        RespValue[] items = new RespValue[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            items[i] = RespValue.bulkString(tokens[i]);
        }
        return registry.execute(null, db, RespValue.array(items));
    }

    @Test
    @DisplayName("SET and GET simple string values")
    void testSetAndGet() {
        RespValue setResp = execute("SET", "mykey", "myval");
        assertEquals("OK", setResp.asString());

        RespValue getResp = execute("GET", "mykey");
        assertEquals("myval", getResp.asString());

        RespValue nonExistent = execute("GET", "notfound");
        assertTrue(nonExistent.isNull());
    }

    @Test
    @DisplayName("SET with NX and XX options")
    void testSetNxXx() {
        // NX on non-existing key -> OK
        RespValue r1 = execute("SET", "k1", "v1", "NX");
        assertEquals("OK", r1.asString());

        // NX on existing key -> null bulk string
        RespValue r2 = execute("SET", "k1", "v2", "NX");
        assertTrue(r2.isNull());
        assertEquals("v1", execute("GET", "k1").asString());

        // XX on non-existing key -> null bulk string
        RespValue r3 = execute("SET", "k2", "v2", "XX");
        assertTrue(r3.isNull());

        // XX on existing key -> OK
        RespValue r4 = execute("SET", "k1", "updated", "XX");
        assertEquals("OK", r4.asString());
        assertEquals("updated", execute("GET", "k1").asString());
    }

    @Test
    @DisplayName("SET with EX and PX expiry")
    void testSetExpiry() throws InterruptedException {
        // SET key val PX 60
        execute("SET", "expKey", "temp", "PX", "60");
        assertEquals("temp", execute("GET", "expKey").asString());

        Thread.sleep(80);
        assertTrue(execute("GET", "expKey").isNull());

        // SET EX / PX overflow protection
        RespValue exOverflow = execute("SET", "kOverflow", "v", "EX", String.valueOf(Long.MAX_VALUE));
        assertEquals(RespType.ERROR, exOverflow.getType());
        assertTrue(exOverflow.asString().contains("invalid expire time"));

        RespValue pxOverflow = execute("SET", "kOverflow", "v", "PX", String.valueOf(Long.MAX_VALUE));
        assertEquals(RespType.ERROR, pxOverflow.getType());
        assertTrue(pxOverflow.asString().contains("invalid expire time"));
    }

    @Test
    @DisplayName("DEL and EXISTS commands")
    void testDelAndExists() {
        execute("SET", "a", "1");
        execute("SET", "b", "2");

        assertEquals(2L, execute("EXISTS", "a", "b", "c").asLong());

        assertEquals(1L, execute("DEL", "a", "c").asLong());
        assertEquals(0L, execute("EXISTS", "a").asLong());
        assertEquals(1L, execute("EXISTS", "b").asLong());
    }

    @Test
    @DisplayName("INCR, DECR, and INCRBY commands")
    void testIncrDecrIncrby() {
        // Increment non-existing key starts at 1
        assertEquals(1L, execute("INCR", "counter").asLong());
        assertEquals(2L, execute("INCR", "counter").asLong());
        assertEquals(1L, execute("DECR", "counter").asLong());
        assertEquals(11L, execute("INCRBY", "counter", "10").asLong());
        assertEquals(6L, execute("INCRBY", "counter", "-5").asLong());

        // Value not an integer returns error
        execute("SET", "strVal", "hello");
        RespValue err = execute("INCR", "strVal");
        assertEquals(RespType.ERROR, err.getType());
        assertTrue(err.asString().contains("not an integer"));

        // Integer overflow returns error
        execute("SET", "maxVal", Long.toString(Long.MAX_VALUE));
        RespValue overflowErr = execute("INCR", "maxVal");
        assertEquals(RespType.ERROR, overflowErr.getType());
        assertEquals("ERR increment or decrement would overflow", overflowErr.asString());

        // Integer underflow returns error
        execute("SET", "minVal", Long.toString(Long.MIN_VALUE));
        RespValue underflowErr = execute("DECR", "minVal");
        assertEquals(RespType.ERROR, underflowErr.getType());
        assertEquals("ERR increment or decrement would overflow", underflowErr.asString());
    }

    @Test
    @DisplayName("MSET and MGET commands")
    void testMsetMget() {
        assertEquals("OK", execute("MSET", "k1", "v1", "k2", "v2", "k3", "v3").asString());

        RespValue mgetResp = execute("MGET", "k1", "missing", "k3");
        assertEquals(RespType.ARRAY, mgetResp.getType());
        assertEquals(3, mgetResp.asArray().size());
        assertEquals("v1", mgetResp.asArray().get(0).asString());
        assertTrue(mgetResp.asArray().get(1).isNull());
        assertEquals("v3", mgetResp.asArray().get(2).asString());
    }

    @Test
    @DisplayName("Wrong type operation error")
    void testWrongType() {
        execute("LPUSH", "mylist", "item1");
        RespValue getResp = execute("GET", "mylist");
        assertEquals(RespType.ERROR, getResp.getType());
        assertTrue(getResp.asString().startsWith("WRONGTYPE"));
    }

    @Test
    @DisplayName("Strict Redis string2ll parsing and SET EXAT/PXAT/KEEPTTL")
    void testStrictIntegerAndSetOptions() {
        execute("SET", "badPlus", "+5");
        assertEquals(RespType.ERROR, execute("INCR", "badPlus").getType());
        execute("SET", "badSpace", " 5");
        assertEquals(RespType.ERROR, execute("INCR", "badSpace").getType());
        execute("SET", "badZero", "05");
        assertEquals(RespType.ERROR, execute("INCR", "badZero").getType());
        execute("SET", "badNegZero", "-0");
        assertEquals(RespType.ERROR, execute("INCR", "badNegZero").getType());
        assertEquals(RespType.ERROR, execute("INCRBY", "c", "+2").getType());
        assertEquals(RespType.ERROR, execute("SET", "k", "v", "EX", "+5").getType());
        assertEquals(RespType.ERROR, execute("SET", "k", "v", "EX", "1.5").getType());

        long futureMs = System.currentTimeMillis() + 60_000L;
        assertEquals("OK", execute("SET", "ttlKey", "v1", "PXAT", Long.toString(futureMs)).asString());
        assertTrue(execute("TTL", "ttlKey").asLong() > 20L);
        assertEquals("OK", execute("SET", "ttlKey", "v2", "KEEPTTL").asString());
        assertTrue(execute("TTL", "ttlKey").asLong() > 20L);
        assertEquals("v2", execute("GET", "ttlKey").asString());

        // Null bulk strings in SET options or MSET return syntax error without NPE or partial write
        RespValue badSetOpt = registry.execute(null, db, RespValue.array(
                RespValue.bulkString("SET"), RespValue.bulkString("k"), RespValue.bulkString("v"), RespValue.nullBulkString()
        ));
        assertEquals(RespType.ERROR, badSetOpt.getType());
        assertTrue(badSetOpt.asString().contains("syntax error"));

        RespValue badMset = registry.execute(null, db, RespValue.array(
                RespValue.bulkString("MSET"),
                RespValue.bulkString("mset1"), RespValue.bulkString("val1"),
                RespValue.bulkString("mset2"), RespValue.nullBulkString()
        ));
        assertEquals(RespType.ERROR, badMset.getType());
        assertNull(db.get("mset1"));
    }
}
