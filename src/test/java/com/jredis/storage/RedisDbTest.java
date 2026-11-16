package com.jredis.storage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class RedisDbTest {
    private RedisDb db;

    @BeforeEach
    void setUp() {
        db = new RedisDb();
    }

    @Test
    @DisplayName("Basic CRUD on storage")
    void testBasicCrud() {
        assertNull(db.get("k1"));
        assertFalse(db.exists("k1"));

        db.put("k1", RedisObject.ofString("v1"));
        assertTrue(db.exists("k1"));
        assertEquals("v1", db.get("k1").asString());
        assertEquals(1, db.size());

        assertTrue(db.delete("k1"));
        assertFalse(db.exists("k1"));
        assertEquals(0, db.size());
    }

    @Test
    @DisplayName("Passive (lazy) key expiration on access")
    void testPassiveExpiration() throws InterruptedException {
        RedisObject obj = RedisObject.ofString("temporary");
        obj.setExpireAtMillis(System.currentTimeMillis() + 50);
        db.put("tempKey", obj);

        // Before expiry
        assertNotNull(db.get("tempKey"));
        assertTrue(db.exists("tempKey"));

        // Wait past expiry
        Thread.sleep(70);

        // Passive check should clean it up
        assertNull(db.get("tempKey"));
        assertFalse(db.exists("tempKey"));
        assertEquals(0, db.size());
        assertEquals(1, db.getTotalKeysExpired());
    }

    @Test
    @DisplayName("Active expiration cycle cleans up expired keys")
    void testActiveExpiration() throws InterruptedException {
        for (int i = 0; i < 10; i++) {
            RedisObject obj = RedisObject.ofString("val" + i);
            obj.setExpireAtMillis(System.currentTimeMillis() + 40);
            db.put("key" + i, obj);
        }

        assertEquals(10, db.size());
        Thread.sleep(60);

        // Run active expiration sweep
        int expired = db.activeExpireCycle(20);
        assertEquals(10, expired);
        assertEquals(0, db.size());
    }

    @Test
    @DisplayName("FLUSHDB clears all keys")
    void testFlushDb() {
        db.put("k1", RedisObject.ofString("v1"));
        db.put("k2", RedisObject.ofString("v2"));
        assertEquals(2, db.size());

        db.flushDb();
        assertEquals(0, db.size());
        assertFalse(db.exists("k1"));
    }
}
