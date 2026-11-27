package com.jredis.commands;

import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class KeyCommandsTest {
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
    @DisplayName("EXPIRE and TTL workflow")
    void testExpireAndTtl() throws InterruptedException {
        execute("SET", "key1", "val1");
        assertEquals(-1L, execute("TTL", "key1").asLong());
        assertEquals(-2L, execute("TTL", "nonExistent").asLong());

        assertEquals(1L, execute("EXPIRE", "key1", "10").asLong());
        long ttl = execute("TTL", "key1").asLong();
        assertTrue(ttl >= 8 && ttl <= 10);

        assertEquals(0L, execute("EXPIRE", "nonExistent", "10").asLong());
    }

    @Test
    @DisplayName("PEXPIRE and PTTL workflow")
    void testPexpireAndPttl() {
        execute("SET", "keyP", "valP");
        assertEquals(-1L, execute("PTTL", "keyP").asLong());

        assertEquals(1L, execute("PEXPIRE", "keyP", "5000").asLong());
        long pttl = execute("PTTL", "keyP").asLong();
        assertTrue(pttl > 0 && pttl <= 5000);
    }

    @Test
    @DisplayName("PERSIST removes expiration")
    void testPersist() {
        execute("SET", "k", "v", "EX", "100");
        assertTrue(execute("TTL", "k").asLong() > 0);

        assertEquals(1L, execute("PERSIST", "k").asLong());
        assertEquals(-1L, execute("TTL", "k").asLong());

        assertEquals(0L, execute("PERSIST", "k").asLong());
        assertEquals(0L, execute("PERSIST", "nonExistent").asLong());
    }

    @Test
    @DisplayName("TYPE command returns accurate Redis type names")
    void testTypeCommand() {
        assertEquals("none", execute("TYPE", "missing").asString());

        execute("SET", "s", "1");
        assertEquals("string", execute("TYPE", "s").asString());

        execute("LPUSH", "l", "1");
        assertEquals("list", execute("TYPE", "l").asString());

        execute("HSET", "h", "f", "v");
        assertEquals("hash", execute("TYPE", "h").asString());

        execute("SADD", "set", "m1");
        assertEquals("set", execute("TYPE", "set").asString());
    }

    @Test
    @DisplayName("EXPIRE and PEXPIRE overflow protection")
    void testExpireOverflowProtection() {
        execute("SET", "overflowKey", "val");

        // Huge seconds causing Long multiplication overflow
        RespValue errExpire = execute("EXPIRE", "overflowKey", String.valueOf(Long.MAX_VALUE));
        assertEquals(RespType.ERROR, errExpire.getType());
        assertTrue(errExpire.asString().contains("invalid expire time"));

        // Huge millis causing Long addition overflow
        RespValue errPexpire = execute("PEXPIRE", "overflowKey", String.valueOf(Long.MAX_VALUE));
        assertEquals(RespType.ERROR, errPexpire.getType());
        assertTrue(errPexpire.asString().contains("invalid expire time"));
    }

    @Test
    @DisplayName("KEYS safe iterative glob matching and expired key filtering")
    void testKeysGlobMatching() throws InterruptedException {
        execute("SET", "user:1", "a");
        execute("SET", "user:2", "b");
        execute("SET", "order:1", "c");
        execute("SET", "user:temp", "d", "PX", "40");
        Thread.sleep(60);

        RespValue userKeys = execute("KEYS", "user:*");
        assertEquals(RespType.ARRAY, userKeys.getType());
        assertEquals(2, userKeys.asArray().size());

        RespValue singleChar = execute("KEYS", "user:?");
        assertEquals(2, singleChar.asArray().size());

        RespValue charClass = execute("KEYS", "user:[1]");
        assertEquals(1, charClass.asArray().size());
        assertEquals("user:1", charClass.asArray().get(0).asString());
    }

    @Test
    @DisplayName("SCAN stateless cursor pagination with COUNT, MATCH, and TYPE")
    void testScanPagination() {
        for (int i = 0; i < 15; i++) {
            execute("SET", "item:" + i, "v" + i);
        }
        execute("HSET", "hash:1", "f", "v");

        java.util.Set<String> collected = new java.util.HashSet<>();
        String cursor = "0";
        int iterations = 0;
        do {
            RespValue scanResp = execute("SCAN", cursor, "MATCH", "item:*", "COUNT", "4", "TYPE", "string");
            assertEquals(RespType.ARRAY, scanResp.getType());
            cursor = scanResp.asArray().get(0).asString();
            for (RespValue item : scanResp.asArray().get(1).asArray()) {
                collected.add(item.asString());
            }
            iterations++;
            assertTrue(iterations < 20, "SCAN must converge cleanly");
        } while (!"0".equals(cursor));

        assertEquals(15, collected.size());
        assertFalse(collected.contains("hash:1"));

        // Invalid cursor rejected
        assertEquals(RespType.ERROR, execute("SCAN", "-1").getType());
        assertEquals(RespType.ERROR, execute("SCAN", "+0").getType());
    }

    @Test
    @DisplayName("EXPIREAT, PEXPIREAT, and strict integer rejection")
    void testExpireAtAndStrictParsing() {
        execute("SET", "k", "v");
        long futureMs = System.currentTimeMillis() + 30_000L;
        assertEquals(1L, execute("PEXPIREAT", "k", Long.toString(futureMs)).asLong());
        assertTrue(execute("PTTL", "k").asLong() > 1000L);

        // Past timestamp deletes key immediately
        assertEquals(1L, execute("EXPIREAT", "k", "1000").asLong());
        assertEquals(-2L, execute("TTL", "k").asLong());

        // Strict integer checks reject '+10', ' 10', '10.0', '010'
        execute("SET", "strict", "v");
        assertEquals(RespType.ERROR, execute("EXPIRE", "strict", "+10").getType());
        assertEquals(RespType.ERROR, execute("EXPIRE", "strict", " 10").getType());
        assertEquals(RespType.ERROR, execute("EXPIRE", "strict", "010").getType());
        assertEquals(RespType.ERROR, execute("EXPIRE", "strict", "10.0").getType());
    }
}
