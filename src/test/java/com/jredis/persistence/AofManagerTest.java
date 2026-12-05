package com.jredis.persistence;

import com.jredis.commands.CommandRegistry;
import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.RedisDb;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.SocketChannel;
import java.nio.channels.WritableByteChannel;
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
        assertTrue(rawAof.contains("PXAT"), "Relative EX must be rewritten to atomic SET ... PXAT in AOF");
        assertTrue(rawAof.contains("PEXPIREAT"), "Relative EXPIRE must be rewritten to PEXPIREAT in AOF");
        assertFalse(rawAof.contains("\r\nEX\r\n"), "Relative EX should not be written verbatim to AOF");
        assertFalse(rawAof.contains("\r\nEXPIRE\r\n"), "Relative EXPIRE should be rewritten to PEXPIREAT");

        RedisDb db2 = new RedisDb();
        CommandRegistry reg2 = new CommandRegistry();
        try (AofManager aof2 = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, true)) {
            int replayed = aof2.openAndReplay(db2, reg2, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            assertEquals(6, replayed);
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

    @Test
    @DisplayName("SET+PERSIST and extended TTLs survive delayed AOF replay while expired INCR does not resurrect")
    void testPersistAndIncrReplaySemantics(@TempDir Path tempDir) throws Exception {
        Path aofPath = tempDir.resolve("persist-incr.aof");

        // 1. Verify runtime INCR on an expiring key emits deterministic SET ... PXAT post-state
        RedisDb db1 = new RedisDb();
        CommandRegistry reg1 = new CommandRegistry();
        try (AofManager aof1 = new AofManager(aofPath, AofManager.FsyncPolicy.ALWAYS, true)) {
            aof1.openAndReplay(db1, reg1, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            reg1.setAofManager(aof1);

            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("SET"), RespValue.bulkString("cnt"), RespValue.bulkString("5"),
                    RespValue.bulkString("EX"), RespValue.bulkString("120")
            ));
            reg1.execute(null, db1, RespValue.array(
                    RespValue.bulkString("INCR"), RespValue.bulkString("cnt")
            ));
        }

        String rawIncrAof = Files.readString(aofPath, StandardCharsets.UTF_8);
        assertFalse(rawIncrAof.contains("\r\nINCR\r\n"), "INCR should be rewritten as deterministic SET post-state");
        assertTrue(rawIncrAof.contains("PXAT"), "INCR must preserve original PXAT expiration in AOF");

        // 2. Verify SET+PAST_PXAT followed by PERSIST / future PEXPIREAT survives replay,
        // while SET+PAST_PXAT (plus rewritten INCR post-state) does NOT resurrect
        long futureMs = System.currentTimeMillis() + 300_000L;
        String delayedAof =
                "*5\r\n$3\r\nSET\r\n$4\r\nkept\r\n$3\r\nval\r\n$4\r\nPXAT\r\n$13\r\n1000000000000\r\n" +
                "*2\r\n$7\r\nPERSIST\r\n$4\r\nkept\r\n" +
                "*5\r\n$3\r\nSET\r\n$8\r\nextended\r\n$2\r\nok\r\n$4\r\nPXAT\r\n$13\r\n1000000000000\r\n" +
                "*3\r\n$9\r\nPEXPIREAT\r\n$8\r\nextended\r\n$" + Long.toString(futureMs).length() + "\r\n" + futureMs + "\r\n" +
                "*5\r\n$3\r\nSET\r\n$7\r\nexpired\r\n$2\r\n11\r\n$4\r\nPXAT\r\n$13\r\n1000000000000\r\n";
        Files.writeString(aofPath, delayedAof, StandardCharsets.UTF_8);

        RedisDb db2 = new RedisDb();
        CommandRegistry reg2 = new CommandRegistry();
        try (AofManager aof2 = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, true)) {
            aof2.openAndReplay(db2, reg2, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
        }

        assertNotNull(db2.get("kept"), "PERSISTed key must survive delayed AOF replay");
        assertFalse(db2.get("kept").hasExpiry());
        assertNotNull(db2.get("extended"), "Key whose TTL was extended must survive delayed AOF replay");
        assertTrue(db2.get("extended").getTtlMillis(System.currentTimeMillis()) > 0);
        assertNull(db2.get("expired"), "Expired key with no PERSIST/extension must be purged");
    }

    @Test
    @DisplayName("MULTI/EXEC AOF batches replay atomically and unclosed MULTI blocks are discarded on crash")
    void testMultiExecAofAtomicity(@TempDir Path tempDir) throws Exception {
        Path aofPath = tempDir.resolve("multi.aof");

        RedisDb db1 = new RedisDb();
        CommandRegistry reg1 = new CommandRegistry();
        ClientConnection client = new ClientConnection(SocketChannel.open(), null, reg1, db1);
        try {
            try (AofManager aof1 = new AofManager(aofPath, AofManager.FsyncPolicy.ALWAYS, true)) {
                aof1.openAndReplay(db1, reg1, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
                reg1.setAofManager(aof1);

                reg1.execute(client, db1, RespValue.array(RespValue.bulkString("MULTI")));
                reg1.execute(client, db1, RespValue.array(
                        RespValue.bulkString("SET"), RespValue.bulkString("tx1"), RespValue.bulkString("v1")
                ));
                reg1.execute(client, db1, RespValue.array(
                        RespValue.bulkString("INCR"), RespValue.bulkString("txcnt")
                ));
                RespValue execRes = reg1.execute(client, db1, RespValue.array(RespValue.bulkString("EXEC")));
                assertEquals(RespType.ARRAY, execRes.getType());
            }

            long cleanMultiSize = Files.size(aofPath);
            String raw = Files.readString(aofPath, StandardCharsets.UTF_8);
            assertTrue(raw.contains("\r\nMULTI\r\n"));
            assertTrue(raw.contains("\r\nEXEC\r\n"));

            // Append an incomplete unclosed MULTI transaction simulating a crash before EXEC
            String orphanTx =
                    "*1\r\n$5\r\nMULTI\r\n" +
                    "*3\r\n$3\r\nSET\r\n$6\r\norphan\r\n$3\r\nbad\r\n";
            Files.writeString(aofPath, orphanTx, StandardOpenOption.APPEND);

            // With loadTruncated=false, unclosed MULTI must raise IOException
            RedisDb strictDb = new RedisDb();
            try (AofManager strictAof = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, false)) {
                assertThrows(IOException.class, () ->
                        strictAof.openAndReplay(strictDb, new CommandRegistry(), 512 * 1024 * 1024, 1024 * 1024, 64 * 1024));
            }

            // With loadTruncated=true, incomplete MULTI is discarded and truncated back cleanly
            RedisDb db2 = new RedisDb();
            try (AofManager aof2 = new AofManager(aofPath, AofManager.FsyncPolicy.EVERYSEC, true)) {
                int replayed = aof2.openAndReplay(db2, new CommandRegistry(), 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
                assertEquals(2, replayed);
            }
            assertEquals(cleanMultiSize, Files.size(aofPath));
            assertEquals("v1", db2.get("tx1").asString());
            assertEquals("1", db2.get("txcnt").asString());
            assertNull(db2.get("orphan"));
        } finally {
            client.close();
        }
    }

    @Test
    @DisplayName("Replay errors fail strictly under loadTruncated=false and ALWAYS fsync failures roll back partial writes")
    void testReplayErrorAndFsyncFailureRollback(@TempDir Path tempDir) throws Exception {
        Path errAofPath = tempDir.resolve("badcmd.aof");
        Files.writeString(errAofPath, "*2\r\n$14\r\nUNKNOWNCOMMAND\r\n$1\r\nx\r\n", StandardCharsets.UTF_8);

        AofManager errAof = new AofManager(errAofPath, AofManager.FsyncPolicy.EVERYSEC, false);
        assertThrows(IOException.class, () ->
                errAof.openAndReplay(new RedisDb(), new CommandRegistry(), 512 * 1024 * 1024, 1024 * 1024, 64 * 1024));

        Path rbAofPath = tempDir.resolve("rollback.aof");
        RedisDb db = new RedisDb();
        CommandRegistry reg = new CommandRegistry();
        try (AofManager aof = new AofManager(rbAofPath, AofManager.FsyncPolicy.ALWAYS, true)) {
            aof.openAndReplay(db, reg, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            reg.setAofManager(aof);

            reg.execute(null, db, RespValue.array(RespValue.bulkString("SET"), RespValue.bulkString("ok"), RespValue.bulkString("1")));
            long cleanSize = Files.size(rbAofPath);

            FileChannel original = aof.getChannelForTest();
            try {
                FileChannel partialFailChannel = new FailingForceFileChannel(original, true);
                aof.setChannelForTest(partialFailChannel);

                RespValue res = reg.execute(null, db, RespValue.array(
                        RespValue.bulkString("SET"), RespValue.bulkString("bad"), RespValue.bulkString("2")
                ));
                assertEquals(RespType.ERROR, res.getType());
                assertEquals(cleanSize, Files.size(rbAofPath), "Partial write must be rolled back on I/O failure");

                FileChannel forceFailChannel = new FailingForceFileChannel(original, false);
                aof.setChannelForTest(forceFailChannel);
                assertThrows(IllegalStateException.class, () ->
                        aof.appendCommand(RespValue.array(RespValue.bulkString("SET"), RespValue.bulkString("bad2"), RespValue.bulkString("3"))));
                assertEquals(cleanSize, Files.size(rbAofPath), "Failed fsync under ALWAYS must roll back write");
            } finally {
                aof.setChannelForTest(original);
            }
        }
    }

    @Test
    @DisplayName("Null bulk keys are rejected and DISCARD/EXEC arity errors abort MULTI transactions")
    void testNullBulkKeyAndMultiArityAbort(@TempDir Path tempDir) throws Exception {
        Path aofPath = tempDir.resolve("nullkey.aof");
        RedisDb db = new RedisDb();
        CommandRegistry reg = new CommandRegistry();
        ClientConnection client = new ClientConnection(SocketChannel.open(), null, reg, db);
        try (AofManager aof = new AofManager(aofPath, AofManager.FsyncPolicy.ALWAYS, true)) {
            aof.openAndReplay(db, reg, 512 * 1024 * 1024, 1024 * 1024, 64 * 1024);
            reg.setAofManager(aof);

            RespValue incrNull = reg.execute(null, db, RespValue.array(
                    RespValue.bulkString("INCR"), RespValue.nullBulkString()
            ));
            assertEquals(RespType.ERROR, incrNull.getType());
            assertEquals(0, db.size());
            assertEquals(0L, Files.size(aofPath));

            reg.execute(client, db, RespValue.array(RespValue.bulkString("MULTI")));
            reg.execute(client, db, RespValue.array(
                    RespValue.bulkString("SET"), RespValue.bulkString("shouldabort"), RespValue.bulkString("v")
            ));
            RespValue badDiscard = reg.execute(client, db, RespValue.array(
                    RespValue.bulkString("DISCARD"), RespValue.bulkString("extra")
            ));
            assertEquals(RespType.ERROR, badDiscard.getType());
            assertTrue(client.isInMulti());

            RespValue execRes = reg.execute(client, db, RespValue.array(RespValue.bulkString("EXEC")));
            assertEquals(RespType.ERROR, execRes.getType());
            assertTrue(execRes.asString().startsWith("EXECABORT"));
            assertNull(db.get("shouldabort"));
        } finally {
            client.close();
        }
    }

    private static final class FailingForceFileChannel extends FileChannel {
        private final FileChannel delegate;
        private final boolean failWrite;

        FailingForceFileChannel(FileChannel delegate, boolean failWrite) {
            this.delegate = delegate;
            this.failWrite = failWrite;
        }

        @Override
        public int write(ByteBuffer src) throws IOException {
            if (failWrite && src.remaining() > 4) {
                ByteBuffer partial = src.slice();
                partial.limit(4);
                delegate.write(partial);
                src.position(src.position() + 4);
                throw new IOException("Simulated partial write failure");
            }
            return delegate.write(src);
        }

        @Override
        public void force(boolean metaData) throws IOException {
            throw new IOException("Simulated fsync failure");
        }

        @Override public int read(ByteBuffer dst) throws IOException { return delegate.read(dst); }
        @Override public long read(ByteBuffer[] dsts, int offset, int length) throws IOException { return delegate.read(dsts, offset, length); }
        @Override public long write(ByteBuffer[] srcs, int offset, int length) throws IOException { return delegate.write(srcs, offset, length); }
        @Override public long position() throws IOException { return delegate.position(); }
        @Override public FileChannel position(long newPosition) throws IOException { delegate.position(newPosition); return this; }
        @Override public long size() throws IOException { return delegate.size(); }
        @Override public FileChannel truncate(long size) throws IOException { delegate.truncate(size); return this; }
        @Override public long transferTo(long position, long count, WritableByteChannel target) throws IOException { return delegate.transferTo(position, count, target); }
        @Override public long transferFrom(ReadableByteChannel src, long position, long count) throws IOException { return delegate.transferFrom(src, position, count); }
        @Override public int read(ByteBuffer dst, long position) throws IOException { return delegate.read(dst, position); }
        @Override public int write(ByteBuffer src, long position) throws IOException { return delegate.write(src, position); }
        @Override public MappedByteBuffer map(MapMode mode, long position, long size) throws IOException { return delegate.map(mode, position, size); }
        @Override public FileLock lock(long position, long size, boolean shared) throws IOException { return delegate.lock(position, size, shared); }
        @Override public FileLock tryLock(long position, long size, boolean shared) throws IOException { return delegate.tryLock(position, size, shared); }
        @Override protected void implCloseChannel() throws IOException {}
    }
}
