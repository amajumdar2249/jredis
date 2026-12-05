package com.jredis.commands;

import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class ServerCommandsTest {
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
    @DisplayName("PING, ECHO, and QUIT commands")
    void testBasicServerCommands() {
        assertEquals("PONG", execute("PING").asString());
        assertEquals("hello", execute("PING", "hello").asString());
        assertEquals("echo me", execute("ECHO", "echo me").asString());
        assertEquals("OK", execute("QUIT").asString());
    }

    @Test
    @DisplayName("HELLO command handshake (RESP2 fallback support)")
    void testHelloCommand() {
        // HELLO 2 / default HELLO returns server metadata array
        RespValue hello2 = execute("HELLO");
        assertEquals(RespType.ARRAY, hello2.getType());
        List<RespValue> items = hello2.asArray();
        assertTrue(items.size() >= 4);
        assertEquals("server", items.get(0).asString());
        assertEquals("redis", items.get(1).asString());

        // HELLO 3 returns NOPROTO error for client fallback to RESP2
        RespValue hello3 = execute("HELLO", "3");
        assertEquals(RespType.ERROR, hello3.getType());
        assertTrue(hello3.asString().contains("NOPROTO"));
    }

    @Test
    @DisplayName("CLIENT command handshake (SETNAME, GETNAME, SETINFO)")
    void testClientCommand() {
        RespValue setname = execute("CLIENT", "SETNAME", "my-app");
        assertEquals("OK", setname.asString());

        RespValue setinfo = execute("CLIENT", "SETINFO", "lib-name", "redis-py");
        assertEquals("OK", setinfo.asString());
    }

    @Test
    @DisplayName("SELECT command database selection")
    void testSelectCommand() {
        assertEquals("OK", execute("SELECT", "0").asString());
        assertEquals("OK", execute("SELECT", "15").asString());

        RespValue outOfRange = execute("SELECT", "16");
        assertEquals(RespType.ERROR, outOfRange.getType());
        assertTrue(outOfRange.asString().contains("out of range"));

        RespValue notInteger = execute("SELECT", "abc");
        assertEquals(RespType.ERROR, notInteger.getType());
    }

    @Test
    @DisplayName("DBSIZE and FLUSHDB semantics")
    void testDbsizeAndFlushDb() {
        assertEquals(0L, execute("DBSIZE").asLong());

        execute("SET", "k1", "v1");
        execute("SET", "k2", "v2");
        assertEquals(2L, execute("DBSIZE").asLong());

        execute("FLUSHDB");
        assertEquals(0L, execute("DBSIZE").asLong());

        execute("SET", "k3", "v3");
        assertEquals("OK", execute("FLUSHDB", "ASYNC").asString());
        assertEquals(0L, execute("DBSIZE").asLong());

        execute("SET", "k4", "v4");
        assertEquals("OK", execute("FLUSHDB", "sync").asString());
        assertEquals(0L, execute("DBSIZE").asLong());

        assertEquals(RespType.ERROR, execute("FLUSHDB", "INVALID").getType());
        assertEquals(RespType.ERROR, execute("FLUSHDB", "ASYNC", "EXTRA").getType());
    }

    @Test
    @DisplayName("COMMAND and COMMAND DOCS for client handshake")
    void testCommandInspection() {
        RespValue cmdResp = execute("COMMAND");
        assertEquals(RespType.ARRAY, cmdResp.getType());
        assertEquals(0, cmdResp.asArray().size());

        RespValue docsResp = execute("COMMAND", "DOCS");
        assertEquals(RespType.ARRAY, docsResp.getType());
        assertEquals(0, docsResp.asArray().size());
    }

    @Test
    @DisplayName("INFO and CONFIG GET diagnostics")
    void testInfoAndConfigGet() {
        RespValue infoResp = execute("INFO");
        assertEquals(RespType.BULK_STRING, infoResp.getType());
        String infoText = infoResp.asString();
        assertTrue(infoText.contains("redis_version:7.2.0-jredis"));
        assertTrue(infoText.contains("connected_clients:"));
        assertTrue(infoText.contains("keyspace_hits:"));
        assertTrue(infoText.contains("keyspace_misses:"));
        assertTrue(infoText.contains("instantaneous_ops_per_sec:"));

        db.setServerPort(6399);
        RespValue configPort = execute("CONFIG", "GET", "port");
        assertEquals(RespType.ARRAY, configPort.getType());
        assertEquals(2, configPort.asArray().size());
        assertEquals("port", configPort.asArray().get(0).asString());
        assertEquals("6399", configPort.asArray().get(1).asString());

        RespValue configStar = execute("CONFIG", "GET", "*");
        assertEquals(RespType.ARRAY, configStar.getType());
        assertTrue(configStar.asArray().size() >= 6);
        assertEquals("6399", configStar.asArray().get(1).asString());

        assertEquals(RespType.ERROR, execute("CONFIG", "GET").getType());
        assertEquals(RespType.ERROR, execute("CONFIG", "GET", "port", "extra").getType());

        RespValue invalidConfig = execute("CONFIG", "SET", "foo", "bar");
        assertEquals(RespType.ERROR, invalidConfig.getType());

        // Null subcommands / parameters do not throw NPE
        RespValue nullClient = registry.execute(null, db, RespValue.array(RespValue.bulkString("CLIENT"), RespValue.nullBulkString()));
        assertEquals(RespType.ERROR, nullClient.getType());
        assertFalse(nullClient.asString().contains("NullPointer"));

        RespValue nullSlowlog = registry.execute(null, db, RespValue.array(RespValue.bulkString("SLOWLOG"), RespValue.nullBulkString()));
        assertEquals(RespType.ERROR, nullSlowlog.getType());
        assertFalse(nullSlowlog.asString().contains("NullPointer"));

        // Unknown command with CRLF is sanitized so RESP error line framing cannot break
        RespValue crlfCmd = execute("BAD\r\nCMD");
        assertEquals(RespType.ERROR, crlfCmd.getType());
        assertFalse(crlfCmd.asString().contains("\r"));
        assertFalse(crlfCmd.asString().contains("\n"));
    }
}
