package com.jredis.persistence;

import com.jredis.commands.CommandRegistry;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.*;

public class AofManagerTest {

    @Test
    @DisplayName("AOF persists mutations, rewrites relative TTLs to PEXPIREAT, and replays cleanly")
    void testPersistAndReplayWithAbsoluteExpiry(@TempDir Path tempDir) throws Exception {
        Path aofPath = tempDir.resolve("appendonly.aof");

        RedisDb db1 = new RedisDb();
        CommandRegistry reg1 = new CommandRegistry();
        try (AofManager aof = new AofManager(aofPath, AofManager.FsyncPolicy.ALWAYS, true)) {
            aof.openAndReplay(db1, reg1, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            reg1.setAofManager(aof);

            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("SET"), RespValue.bulkString("k1"), RespValue.bulkString("v1"),
                    RespValue.bulkString("EX"), RespValue.bulkString("120")
            ));
            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("SET"), RespValue.bulkString("k2"), RespValue.bulkString("v2")
            ));
            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("EXPIRE"), RespValue.bulkString("k2"), RespValue.bulkString("60")
            ));
            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("RPUSH"), RespValue.bulkString("mylist"), RespValue.bulkString("a"), RespValue.bulkString("b")
            ));
            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("HSET"), RespValue.bulkString("myhash"), RespValue.bulkString("f1"), RespValue.bulkString("val1")
            ));
            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("SADD"), RespValue.bulkString("myset"), RespValue.bulkString("m1")
            ));
        }

        String rawAof = Files.readString(aofPath, StandardCharsets.UTF_8);
        assertTrue(rawAof.contains("PEXPIREAT"), "Relative EX/EXPIRE must be rewritten to PEXPIREAT in AOF");
        assertFalse(rawAof.contains("\r\nEX\r\n"), "Relative EX should not be written verbatim to AOF");
        assertFalse(rawAof.contains("\r\nEXPIRE\r\n"), "Relative EXPIRE should be rewritten to PEXPIREAT");

        RedisDb db2 = new RedisDb();
        CommandRegistry reg2 = new CommandRegistry();
        try (AofManager aof2 = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, true)) {
            int replayed = aof2.openAndReplay(db2, reg2, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            assertTrue(replayed >= 7);
        }

        assertEquals("v1", db2.get("k1").asString());
        assertTrue(db2.get("k1").getTtlSeconds(System.currentTimeMillis()) > 50);
        assertEquals("v2", db2.get("k2").asString());
        assertTrue(db2.get("k2").getTtlSeconds(System.currentTimeMillis()) > 10);
        assertEquals(2, db2.get("mylist").asList().size());
        assertEquals("val1", new String(db2.get("myhash").asHash().get(com.jredis.storage.ByteArrayWrapper.of("f1")), StandardCharsets.UTF_8));
        assertTrue(db2.get("myset").asSet().contains(com.jredis.storage.ByteArrayWrapper.of("m1")));
    }

    @Test
    @DisplayName("AOF truncated or corrupt tail is safely recovered and file is truncated cleanly")
    void testTruncatedTailRecovery(@TempDir Path tempDir) throws Exception {
        Path aofPath = tempDir.resolve("truncated.aof");

        RedisDb db1 = new RedisDb();
        CommandRegistry reg1 = new CommandRegistry();
        try (AofManager aof = new AofManager(aofPath, AofManager.FsyncPolicy.NO, true)) {
            aof.openAndReplay(db1, reg1, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            reg1.setAofManager(aof);

            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("SET"), RespValue.bulkString("good"), RespValue.bulkString("data")
            ));
        }

        long cleanSize = Files.size(aofPath);
        // Simulate crash mid-write leaving a truncated RESP frame at EOF
        Files.writeString(aofPath, "*3\r\n$3\r\nSET\r\n$7\r\npartial\r\n$10\r\nval", StandardOpenOption.APPEND);
        assertTrue(Files.size(aofPath) > cleanSize);

        RedisDb db2 = new RedisDb();
        CommandRegistry reg2 = new CommandRegistry();
        try (AofManager aof2 = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, true)) {
            int replayed = aof2.openAndReplay(db2, reg2, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            assertEquals(1, replayed);
        }

        assertEquals(cleanSize, Files.size(aofPath), "Truncated tail must be trimmed back to clean boundary");
        assertEquals("data", db2.get("good").asString());
        assertNull(db2.get("partial"));
    }

    @Test
    @DisplayName("Expired PEXPIREAT entries in AOF do not resurrect keys after replay")
    void testPastPexpireAtDoesNotResurrect(@TempDir Path tempDir) throws Exception {
        Path aofPath = tempDir.resolve("expired.aof");
        String staleAof = "*3\r\n$3\r\nSET\r\n$4\r\ndead\r\n$3\r\nval\r\n" +
                "*3\r\n$9\r\nPEXPIREAT\r\n$4\r\ndead\r\n$13\r\n1000000000000\r\n";
        Files.writeString(aofPath, staleAof, StandardCharsets.UTF_8);

        RedisDb db = new RedisDb();
        CommandRegistry reg = new CommandRegistry();
        try (AofManager aof = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, true)) {
            aof.openAndReplay(db, reg, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
        }

        assertNull(db.get("dead"));
        assertEquals(0, db.size());
    }

    @Test
    @DisplayName("Corrupt AOF with loadTruncated=false throws IOException and closes channel cleanly")
    void testCorruptAofNoTruncateClosesHandle(@TempDir Path tempDir) throws Exception {
        Path aofPath = tempDir.resolve("corrupt.aof");
        Files.writeString(aofPath, "$-5\r\n", StandardCharsets.UTF_8);

        RedisDb db = new RedisDb();
        CommandRegistry reg = new CommandRegistry();
        AofManager aof = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, false);
        assertThrows(java.io.IOException.class, () ->
                aof.openAndReplay(db, reg, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024));
        // On Windows, FileChannel must already be closed so deletion succeeds without FileSystemException
        Files.delete(aofPath);
        assertFalse(Files.exists(aofPath));
    }
}
