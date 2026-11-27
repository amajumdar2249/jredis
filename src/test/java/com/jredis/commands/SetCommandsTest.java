package com.jredis.commands;

import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class SetCommandsTest {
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
    @DisplayName("SADD and SCARD functionality")
    void testSaddAndScard() {
        assertEquals(3L, execute("SADD", "myset", "apple", "banana", "cherry").asLong());
        // Adding duplicates
        assertEquals(1L, execute("SADD", "myset", "apple", "date").asLong());
        assertEquals(4L, execute("SCARD", "myset").asLong());
        assertEquals(0L, execute("SCARD", "nonExistent").asLong());
    }

    @Test
    @DisplayName("SMEMBERS and SISMEMBER")
    void testSmembersAndSismember() {
        execute("SADD", "tags", "java", "redis", "nio");

        assertEquals(1L, execute("SISMEMBER", "tags", "java").asLong());
        assertEquals(0L, execute("SISMEMBER", "tags", "python").asLong());

        RespValue membersResp = execute("SMEMBERS", "tags");
        assertEquals(RespType.ARRAY, membersResp.getType());
        List<RespValue> items = membersResp.asArray();
        assertEquals(3, items.size());

        Set<String> set = new HashSet<>();
        for (RespValue item : items) {
            set.add(item.asString());
        }
        assertTrue(set.contains("java"));
        assertTrue(set.contains("redis"));
        assertTrue(set.contains("nio"));
    }

    @Test
    @DisplayName("SREM removes members and deletes empty sets")
    void testSrem() {
        execute("SADD", "colors", "red", "green", "blue");

        assertEquals(2L, execute("SREM", "colors", "red", "yellow", "blue").asLong());
        assertEquals(1L, execute("SCARD", "colors").asLong());

        assertEquals(1L, execute("SREM", "colors", "green").asLong());
        assertEquals(0L, execute("EXISTS", "colors").asLong());
    }

    @Test
    @DisplayName("SSCAN incremental cursor pagination with MATCH and COUNT")
    void testSscan() {
        for (int i = 0; i < 10; i++) {
            execute("SADD", "bigSet", "m_" + i);
        }
        execute("SADD", "bigSet", "skip");

        java.util.Set<String> found = new java.util.HashSet<>();
        String cursor = "0";
        do {
            RespValue res = execute("SSCAN", "bigSet", cursor, "MATCH", "m_*", "COUNT", "3");
            cursor = res.asArray().get(0).asString();
            for (RespValue item : res.asArray().get(1).asArray()) {
                found.add(item.asString());
            }
        } while (!"0".equals(cursor));

        assertEquals(10, found.size());
        assertFalse(found.contains("skip"));

        // Large COUNT with positive cursor must not overflow 64-bit long
        RespValue bigCount = execute("SSCAN", "bigSet", "1", "COUNT", Long.toString(Long.MAX_VALUE));
        assertEquals("0", bigCount.asArray().get(0).asString());
        assertEquals(10, bigCount.asArray().get(1).asArray().size());

        // Null bulk string in SADD must not partially mutate db
        RespValue badSadd = registry.execute(null, db, RespValue.array(
                RespValue.bulkString("SADD"), RespValue.bulkString("atomicSet"),
                RespValue.bulkString("m1"), RespValue.nullBulkString()
        ));
        assertEquals(RespType.ERROR, badSadd.getType());
        assertNull(db.get("atomicSet"));
    }
}
