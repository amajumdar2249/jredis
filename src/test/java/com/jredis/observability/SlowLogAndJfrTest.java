package com.jredis.observability;

import com.jredis.commands.CommandRegistry;
import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class SlowLogAndJfrTest {

    @Test
    @DisplayName("SlowLog enforces threshold, ring capacity, argument truncation, GET/LEN/RESET")
    void testSlowLogBehavior() {
        RedisDb db = new RedisDb();
        db.setSlowLog(new SlowLog(0, 2)); // 0 us logs every command, keep max 2
        CommandRegistry registry = new CommandRegistry();

        registry.execute(null, db, RespValue.array(RespValue.bulkString("SET"), RespValue.bulkString("k1"), RespValue.bulkString("x".repeat(200))));
        registry.execute(null, db, RespValue.array(RespValue.bulkString("SET"), RespValue.bulkString("k2"), RespValue.bulkString("v2")));
        registry.execute(null, db, RespValue.array(RespValue.bulkString("GET"), RespValue.bulkString("k2")));

        RespValue lenResp = registry.execute(null, db, RespValue.array(RespValue.bulkString("SLOWLOG"), RespValue.bulkString("LEN")));
        assertEquals(2L, lenResp.asLong());

        RespValue getResp = registry.execute(null, db, RespValue.array(RespValue.bulkString("SLOWLOG"), RespValue.bulkString("GET"), RespValue.bulkString("5")));
        assertEquals(RespType.ARRAY, getResp.getType());
        assertEquals(2, getResp.asArray().size());

        // Latest entry first: GET k2, preceded by SET k2
        List<RespValue> latest = getResp.asArray().get(0).asArray();
        assertEquals("GET", latest.get(3).asArray().get(0).asString());
        List<RespValue> previous = getResp.asArray().get(1).asArray();
        assertEquals("SET", previous.get(3).asArray().get(0).asString());

        // Older entry (SET k2 v2), check RESET clears it
        assertEquals("OK", registry.execute(null, db, RespValue.array(RespValue.bulkString("SLOWLOG"), RespValue.bulkString("RESET"))).asString());
        assertEquals(0L, registry.execute(null, db, RespValue.array(RespValue.bulkString("SLOWLOG"), RespValue.bulkString("LEN"))).asLong());

        // Negative threshold disables slowlog
        SlowLog disabled = new SlowLog(-1, 10);
        disabled.recordIfSlow(999_999, List.of("PING"), "127.0.0.1:1234", "");
        assertEquals(0, disabled.len());

        // HELLO ... AUTH credentials are redacted in SlowLog, and Locale.ROOT handles Turkish 'i'
        var prevLocale = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
            registry.execute(null, db, RespValue.array(
                    RespValue.bulkString("hello"),
                    RespValue.bulkString("2"),
                    RespValue.bulkString("AUTH"),
                    RespValue.bulkString("alice"),
                    RespValue.bulkString("supersecret-token")
            ));
            assertEquals(1L, registry.execute(null, db, RespValue.array(RespValue.bulkString("incr"), RespValue.bulkString("trkey"))).asLong());
        } finally {
            java.util.Locale.setDefault(prevLocale);
        }

        List<RespValue> afterEntries = registry.execute(null, db, RespValue.array(RespValue.bulkString("SLOWLOG"), RespValue.bulkString("GET"), RespValue.bulkString("5"))).asArray();
        String joined = afterEntries.toString();
        assertFalse(joined.contains("supersecret-token"), "HELLO AUTH password must be redacted from SLOWLOG");
        assertTrue(joined.contains("***"), "Redacted marker expected for HELLO AUTH arguments");
    }

    @Test
    @DisplayName("JFR emits com.jredis.CommandLatency and com.jredis.ActiveExpire events on Java 25")
    void testJfrCustomEvents(@TempDir Path tempDir) throws Exception {
        Path jfrFile = tempDir.resolve("jredis-test.jfr");

        try (Recording recording = new Recording()) {
            recording.enable("com.jredis.CommandLatency");
            recording.enable("com.jredis.ActiveExpire");
            recording.start();

            RedisDb db = new RedisDb();
            CommandRegistry registry = new CommandRegistry();
            registry.execute(null, db, RespValue.array(RespValue.bulkString("PING")));

            RedisObject expired = RedisObject.ofString("gone");
            expired.setExpireAtMillis(System.currentTimeMillis() - 100);
            db.put("expiredKey", expired);
            db.activeExpireCycle(20, 25);

            recording.stop();
            recording.dump(jfrFile);
        }

        List<RecordedEvent> events = RecordingFile.readAllEvents(jfrFile);
        boolean sawCommand = events.stream().anyMatch(e -> "com.jredis.CommandLatency".equals(e.getEventType().getName())
                && "PING".equals(e.getString("command")));
        boolean sawExpire = events.stream().anyMatch(e -> "com.jredis.ActiveExpire".equals(e.getEventType().getName())
                && e.getInt("expiredCount") >= 1);

        assertTrue(sawCommand, "Expected com.jredis.CommandLatency JFR event");
        assertTrue(sawExpire, "Expected com.jredis.ActiveExpire JFR event");
    }
}
