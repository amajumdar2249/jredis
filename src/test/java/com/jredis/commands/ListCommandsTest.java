package com.jredis.commands;

import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class ListCommandsTest {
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
    @DisplayName("LPUSH and RPUSH maintain proper Redis order")
    void testPushAndOrder() {
        // RPUSH mylist a b c -> [a, b, c]
        assertEquals(3L, execute("RPUSH", "mylist", "a", "b", "c").asLong());
        assertEquals(3L, execute("LLEN", "mylist").asLong());

        RespValue range = execute("LRANGE", "mylist", "0", "-1");
        List<RespValue> items = range.asArray();
        assertEquals(3, items.size());
        assertEquals("a", items.get(0).asString());
        assertEquals("b", items.get(1).asString());
        assertEquals("c", items.get(2).asString());

        // LPUSH mylist z -> [z, a, b, c]
        assertEquals(4L, execute("LPUSH", "mylist", "z").asLong());
        RespValue range2 = execute("LRANGE", "mylist", "0", "1");
        assertEquals(2, range2.asArray().size());
        assertEquals("z", range2.asArray().get(0).asString());
        assertEquals("a", range2.asArray().get(1).asString());
    }

    @Test
    @DisplayName("LPOP and RPOP with and without count")
    void testPopOperations() {
        execute("RPUSH", "list", "one", "two", "three", "four");

        // LPOP single
        assertEquals("one", execute("LPOP", "list").asString());
        // RPOP single
        assertEquals("four", execute("RPOP", "list").asString());

        // Pop with count
        RespValue popped = execute("LPOP", "list", "2");
        assertEquals(RespType.ARRAY, popped.getType());
        assertEquals(2, popped.asArray().size());
        assertEquals("two", popped.asArray().get(0).asString());
        assertEquals("three", popped.asArray().get(1).asString());

        // Popping from empty list returns null
        assertTrue(execute("LPOP", "list").isNull());
        assertTrue(execute("RPOP", "list").isNull());
    }

    @Test
    @DisplayName("LRANGE edge cases with negative and out-of-bound indices")
    void testLrangeIndices() {
        execute("RPUSH", "letters", "A", "B", "C", "D", "E");

        // 0 -1 returns all
        assertEquals(5, execute("LRANGE", "letters", "0", "-1").asArray().size());

        // -3 -1 returns last 3: C, D, E
        List<RespValue> slice = execute("LRANGE", "letters", "-3", "-1").asArray();
        assertEquals(3, slice.size());
        assertEquals("C", slice.get(0).asString());
        assertEquals("D", slice.get(1).asString());
        assertEquals("E", slice.get(2).asString());

        // start > stop returns empty array
        assertEquals(0, execute("LRANGE", "letters", "3", "1").asArray().size());

        // out of bounds stop clamped
        assertEquals(5, execute("LRANGE", "letters", "0", "100").asArray().size());

        // Null bulk string in LPUSH/RPUSH must not partially mutate db
        RespValue badLpush = registry.execute(null, db, RespValue.array(
                RespValue.bulkString("LPUSH"), RespValue.bulkString("atomicList"),
                RespValue.bulkString("a"), RespValue.nullBulkString()
        ));
        assertEquals(RespType.ERROR, badLpush.getType());
        assertNull(db.get("atomicList"));
    }
}
