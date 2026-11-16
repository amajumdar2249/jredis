package com.jredis.commands;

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
}
