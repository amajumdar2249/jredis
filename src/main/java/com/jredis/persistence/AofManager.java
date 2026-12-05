package com.jredis.persistence;

import com.jredis.commands.CommandRegistry;
import com.jredis.protocol.RespParser;
import com.jredis.protocol.RespSerializer;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import com.jredis.util.LogSanitizer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Locale;

/**
 * Append-Only File (AOF) persistence manager for jredis.
 *
 * <p>Supports {@code always}, {@code everysec}, and {@code no} fsync policies,
 * rewrites relative expirations to absolute {@code PEXPIREAT} timestamps, and safely
 * recovers from truncated or corrupt AOF tails on startup.
 */
public class AofManager implements AutoCloseable {

    private static final Logger LOGGER = System.getLogger(AofManager.class.getName());

    public enum FsyncPolicy {
        ALWAYS,
        EVERYSEC,
        NO;

        public static FsyncPolicy parse(String value) {
            if (value == null) {
                return EVERYSEC;
            }
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "always" -> ALWAYS;
                case "no" -> NO;
                default -> EVERYSEC;
            };
        }
    }

    private final Path filePath;
    private final FsyncPolicy fsyncPolicy;
    private final boolean loadTruncated;
    private FileChannel channel;
    private boolean replaying = false;
    private boolean dirtySinceLastSync = false;
    private long lastFsyncNanos = System.nanoTime();

    public AofManager(Path filePath, FsyncPolicy fsyncPolicy, boolean loadTruncated) {
        this.filePath = filePath;
        this.fsyncPolicy = fsyncPolicy != null ? fsyncPolicy : FsyncPolicy.EVERYSEC;
        this.loadTruncated = loadTruncated;
    }

    /**
     * Opens the AOF file (creating parent directories if needed) and replays existing
     * commands into {@code db} before client connections are accepted.
     */
    public synchronized int openAndReplay(RedisDb db, CommandRegistry registry, int maxBulkLength, int maxMultiBulkCount, int maxInlineLength) throws IOException {
        Path parent = filePath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        this.channel = FileChannel.open(
                filePath,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );

        int replayedCount = 0;
        try {
            long fileSize = channel.size();
            if (fileSize > 0) {
                replaying = true;
                try {
                    replayedCount = replayExisting(db, registry, maxBulkLength, maxMultiBulkCount, maxInlineLength);
                } finally {
                    replaying = false;
                }
            }

            channel.position(channel.size());
            lastFsyncNanos = System.nanoTime();
            return replayedCount;
        } catch (Throwable t) {
            try {
                this.channel.close();
            } catch (IOException ignored) {}
            this.channel = null;
            throw t;
        }
    }

    private int replayExisting(RedisDb db, CommandRegistry registry, int maxBulkLength, int maxMultiBulkCount, int maxInlineLength) throws IOException {
        channel.position(0);
        ByteBuffer buf = ByteBuffer.allocate(64 * 1024);
        long bufferFileStartOffset = 0;
        long lastValidOffset = 0;
        int commandsReplayed = 0;
        boolean truncatingTail = false;

        while (true) {
            int bytesRead = channel.read(buf);
            buf.flip();

            while (buf.hasRemaining()) {
                int posBefore = buf.position();
                RespValue cmd;
                try {
                    cmd = RespParser.parse(buf, maxBulkLength, maxMultiBulkCount, maxInlineLength);
                } catch (RespParser.ProtocolException e) {
                    if (loadTruncated) {
                        LOGGER.log(Level.WARNING,
                                "Corrupt AOF record at byte offset {0} ({1}); truncating tail to {2}",
                                lastValidOffset, LogSanitizer.sanitize(e.getMessage()), lastValidOffset);
                        truncatingTail = true;
                        break;
                    }
                    throw new IOException("Corrupt AOF file at offset " + lastValidOffset + ": " + e.getMessage(), e);
                }

                if (cmd == null) {
                    // Incomplete packet in buffer
                    buf.position(posBefore);
                    break;
                }

                int consumed = buf.position() - posBefore;
                lastValidOffset = bufferFileStartOffset + posBefore + consumed;

                if (cmd.asArray() != null && !cmd.asArray().isEmpty()) {
                    registry.executeForReplay(db, cmd);
                    commandsReplayed++;
                }
            }

            if (truncatingTail) {
                break;
            }

            long remaining = buf.remaining();
            bufferFileStartOffset = lastValidOffset;

            if (bytesRead == -1) {
                if (remaining > 0) {
                    if (loadTruncated) {
                        LOGGER.log(Level.WARNING,
                                "Truncated AOF tail detected ({0} trailing bytes); truncating file to {1}",
                                remaining, lastValidOffset);
                        truncatingTail = true;
                    } else {
                        throw new IOException("Unexpected EOF in AOF file at offset " + lastValidOffset);
                    }
                }
                break;
            }

            if (buf.position() == 0 && buf.limit() == buf.capacity()) {
                long maxCap = Math.min((long) maxBulkLength + 1024L * 1024L, 1024L * 1024L * 1024L);
                if (buf.capacity() >= maxCap) {
                    if (loadTruncated) {
                        truncatingTail = true;
                        break;
                    }
                    throw new IOException("AOF command exceeds maximum buffer size");
                }
                int nextCap = (int) Math.min(maxCap, (long) buf.capacity() * 2L);
                ByteBuffer expanded = ByteBuffer.allocate(nextCap);
                expanded.put(buf);
                buf = expanded;
            } else {
                buf.compact();
            }
        }

        if (truncatingTail && lastValidOffset < channel.size()) {
            channel.truncate(lastValidOffset);
            channel.force(true);
        }

        return commandsReplayed;
    }

    /**
     * Appends one or more RESP command frames to the AOF file and applies the configured fsync policy.
     */
    public synchronized void appendCommands(List<RespValue> commands) {
        if (replaying || channel == null || !channel.isOpen() || commands == null || commands.isEmpty()) {
            return;
        }

        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(128);
            for (RespValue cmd : commands) {
                if (cmd != null) {
                    out.write(RespSerializer.serialize(cmd));
                }
            }
            byte[] bytes = out.toByteArray();
            if (bytes.length == 0) {
                return;
            }

            ByteBuffer buf = ByteBuffer.wrap(bytes);
            while (buf.hasRemaining()) {
                channel.write(buf);
            }
            dirtySinceLastSync = true;

            if (fsyncPolicy == FsyncPolicy.ALWAYS) {
                channel.force(true);
                dirtySinceLastSync = false;
                lastFsyncNanos = System.nanoTime();
            }
        } catch (IOException e) {
            LOGGER.log(Level.ERROR, "Failed to append to AOF file: {0}", LogSanitizer.sanitize(e.getMessage()));
        }
    }

    public void appendCommand(RespValue command) {
        if (command != null) {
            appendCommands(List.of(command));
        }
    }

    /**
     * Called periodically from serverCron (~100ms) to perform {@code everysec} fsync.
     */
    public synchronized void maybeFsyncEverySec(long nowNanos) {
        if (channel == null || !channel.isOpen() || fsyncPolicy != FsyncPolicy.EVERYSEC || !dirtySinceLastSync) {
            return;
        }
        if (nowNanos - lastFsyncNanos >= 1_000_000_000L) {
            try {
                channel.force(false);
                dirtySinceLastSync = false;
                lastFsyncNanos = nowNanos;
            } catch (IOException e) {
                LOGGER.log(Level.ERROR, "AOF everysec fsync failed: {0}", LogSanitizer.sanitize(e.getMessage()));
            }
        }
    }

    public boolean isReplaying() {
        return replaying;
    }

    public Path getFilePath() {
        return filePath;
    }

    public FsyncPolicy getFsyncPolicy() {
        return fsyncPolicy;
    }

    @Override
    public synchronized void close() throws IOException {
        if (channel != null && channel.isOpen()) {
            try {
                if (dirtySinceLastSync && fsyncPolicy != FsyncPolicy.NO) {
                    channel.force(true);
                    dirtySinceLastSync = false;
                }
            } finally {
                channel.close();
            }
        }
    }
}
