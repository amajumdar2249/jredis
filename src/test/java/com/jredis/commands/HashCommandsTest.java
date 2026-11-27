package com.jredis.commands;

import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class HashCommandsTest {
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
    @DisplayName("HSET and HGET functionality")
    void testHsetAndHget() {
        // HSET adds 2 new fields
        assertEquals(2L, execute("HSET", "user:100", "name", "Alice", "city", "Wonderland").asLong());

        // Update 1 existing field and 1 new field
        assertEquals(1L, execute("HSET", "user:100", "name", "Bob", "country", "Fiction").asLong());

        assertEquals("Bob", execute("HGET", "user:100", "name").asString());
        assertEquals("Wonderland", execute("HGET", "user:100", "city").asString());
        assertTrue(execute("HGET", "user:100", "missing").isNull());
        assertTrue(execute("HGET", "missingHash", "field").isNull());
    }

    @Test
    @DisplayName("HDEL, HEXISTS, and HLEN")
    void testHdelHexistsHlen() {
        execute("HSET", "profile", "f1", "v1", "f2", "v2", "f3", "v3");

        assertEquals(3L, execute("HLEN", "profile").asLong());
        assertEquals(1L, execute("HEXISTS", "profile", "f2").asLong());
        assertEquals(0L, execute("HEXISTS", "profile", "notHere").asLong());

        assertEquals(2L, execute("HDEL", "profile", "f1", "f3", "f99").asLong());
        assertEquals(1L, execute("HLEN", "profile").asLong());

        // Delete last field deletes key
        assertEquals(1L, execute("HDEL", "profile", "f2").asLong());
        assertEquals(0L, execute("EXISTS", "profile").asLong());
    }

    @Test
    @DisplayName("HGETALL and HMGET")
    void testHgetallAndHmget() {
        execute("HSET", "car", "make", "Tesla", "model", "Model 3");

        RespValue all = execute("HGETALL", "car");
        assertEquals(RespType.ARRAY, all.getType());
        assertEquals(4, all.asArray().size());

        RespValue multi = execute("HMGET", "car", "make", "color", "model");
        assertEquals(RespType.ARRAY, multi.getType());
        List<RespValue> items = multi.asArray();
        assertEquals(3, items.size());
        assertEquals("Tesla", items.get(0).asString());
        assertTrue(items.get(1).isNull());
        assertEquals("Model 3", items.get(2).asString());
    }

    @Test
    @DisplayName("HSCAN incremental cursor pagination with MATCH and COUNT")
    void testHscan() {
        for (int i = 0; i < 12; i++) {
            execute("HSET", "bigHash", "f_" + i, "v_" + i);
        }
        execute("HSET", "bigHash", "other", "x");

        java.util.Map<String, String> found = new java.util.HashMap<>();
        String cursor = "0";
        do {
            RespValue res = execute("HSCAN", "bigHash", cursor, "MATCH", "f_*", "COUNT", "5");
            cursor = res.asArray().get(0).asString();
            List<RespValue> flat = res.asArray().get(1).asArray();
            for (int i = 0; i < flat.size(); i += 2) {
                found.put(flat.get(i).asString(), flat.get(i + 1).asString());
            }
        } while (!"0".equals(cursor));

        assertEquals(12, found.size());
        assertFalse(found.containsKey("other"));

        // Large COUNT with positive cursor must not overflow 64-bit long
        RespValue bigCount = execute("HSCAN", "bigHash", "1", "COUNT", Long.toString(Long.MAX_VALUE));
        assertEquals("0", bigCount.asArray().get(0).asString());
        assertEquals(24, bigCount.asArray().get(1).asArray().size());

        // Null bulk string in HSET must not partially mutate db
        RespValue badHset = registry.execute(null, db, RespValue.array(
                RespValue.bulkString("HSET"), RespValue.bulkString("atomicHash"),
                RespValue.bulkString("f1"), RespValue.bulkString("v1"),
                RespValue.bulkString("f2"), RespValue.nullBulkString()
        ));
        assertEquals(RespType.ERROR, badHset.getType());
        assertNull(db.get("atomicHash"));
    }
}
