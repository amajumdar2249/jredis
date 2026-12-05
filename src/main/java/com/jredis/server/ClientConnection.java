package com.jredis.server;

import com.jredis.commands.CommandRegistry;
import com.jredis.config.ServerConfig;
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
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

/**
 * Encapsulates the state, transaction queue, and non-blocking I/O operations
 * (including gathering writes and buffer memory safeguards) of a connected client.
 */
public class ClientConnection {
    private static final Logger LOGGER = System.getLogger(ClientConnection.class.getName());
    private static final int INITIAL_READ_BUFFER_SIZE = 64 * 1024;
    private static final int MAX_GATHERING_BATCH = 64;
    private static final int BATCH_FLUSH_THRESHOLD = 64 * 1024;

    private final SocketChannel channel;
    private final SelectionKey key;
    private final CommandRegistry registry;
    private final RedisDb db;
    private final ServerConfig config;

    private ByteBuffer readBuffer = ByteBuffer.allocate(INITIAL_READ_BUFFER_SIZE);
    private final Queue<ByteBuffer> writeQueue = new ArrayDeque<>();
    private int queuedOutputBytes = 0;
    private long lastActiveTimeMillis = System.currentTimeMillis();
    private String name;
    private boolean quitRequested = false;
    private boolean closed = false;

    // Transaction state (MULTI / EXEC / DISCARD)
    private boolean inMulti = false;
    private boolean multiDirty = false;
    private final List<RespValue> txQueue = new ArrayList<>();

    public ClientConnection(SocketChannel channel, SelectionKey key, CommandRegistry registry, RedisDb db) {
        this(channel, key, registry, db, new ServerConfig());
    }

    public ClientConnection(SocketChannel channel, SelectionKey key, CommandRegistry registry, RedisDb db, ServerConfig config) {
        this.channel = channel;
        this.key = key;
        this.registry = registry;
        this.db = db;
        this.config = config != null ? config : new ServerConfig();
    }

    /**
     * Reads available bytes from the socket channel and executes parsed commands.
     */
    public void handleRead() throws IOException {
        if (closed || quitRequested) {
            return;
        }
        lastActiveTimeMillis = System.currentTimeMillis();

        int bytesRead;
        try {
            bytesRead = channel.read(readBuffer);
        } catch (IOException e) {
            close();
            return;
        }

        if (bytesRead == -1) {
            // EOF reached: client disconnected
            close();
            return;
        }

        if (bytesRead == 0) {
            return;
        }

        readBuffer.flip();

        ByteArrayOutputStream batchOut = new ByteArrayOutputStream();
        while (readBuffer.hasRemaining()) {
            RespValue cmd;
            try {
                cmd = RespParser.parse(readBuffer, config.getMaxBulkLength(), config.getMaxMultiBulkCount(), config.getMaxInlineLength());
            } catch (RespParser.ProtocolException e) {
                LOGGER.log(Level.WARNING,
                        "Protocol error from client {0}: {1}",
                        LogSanitizer.sanitize(getRemoteAddressString()),
                        LogSanitizer.sanitize(e.getMessage()));
                closeAfterProtocolError(batchOut, "ERR Protocol error: " + e.getMessage());
                return;
            }

            if (cmd == null) {
                // Incomplete packet in buffer, await more data
                break;
            }

            if (cmd.asArray() != null && cmd.asArray().isEmpty()) {
                // Ignore empty inline commands (e.g. blank lines from telnet)
                continue;
            }

            RespValue response = registry.execute(this, db, cmd);
            if (response != null) {
                byte[] respBytes = RespSerializer.serialize(response);
                batchOut.write(respBytes);
                if (batchOut.size() >= BATCH_FLUSH_THRESHOLD) {
                    enqueueWrite(batchOut.toByteArray());
                    batchOut.reset();
                    if (closed) {
                        return;
                    }
                }
            }

            if (quitRequested) {
                if (key != null && key.isValid()) {
                    key.interestOps(key.interestOps() & ~SelectionKey.OP_READ);
                }
                break;
            }
        }

        if (batchOut.size() > 0) {
            enqueueWrite(batchOut.toByteArray());
        }

        if (closed) {
            return;
        }

        // Prepare buffer for subsequent reads with heap memory safeguard
        if (!readBuffer.hasRemaining() && readBuffer.capacity() > INITIAL_READ_BUFFER_SIZE) {
            // Shrink oversized buffer back to baseline 64KB once fully drained
            readBuffer = ByteBuffer.allocate(INITIAL_READ_BUFFER_SIZE);
        } else if (readBuffer.position() == 0 && readBuffer.limit() == readBuffer.capacity()) {
            // Buffer is completely full and could not parse a complete token: expand buffer
            long maxQueryBuf = Math.min((long) config.getMaxBulkLength() + 1024L * 1024L, 1024L * 1024L * 1024L);
            if (readBuffer.capacity() >= maxQueryBuf) {
                closeAfterProtocolError(null, "ERR Protocol error: too big inline request");
                return;
            }
            int newCapacity = (int) Math.min(maxQueryBuf, (long) readBuffer.capacity() * 2L);
            ByteBuffer expanded = ByteBuffer.allocate(newCapacity);
            expanded.put(readBuffer);
            readBuffer = expanded;
        } else {
            readBuffer.compact();
        }

        // Flush any pending responses
        flushWrites();
    }

    /**
     * Called when the channel is ready for writing.
     */
    public void handleWrite() throws IOException {
        lastActiveTimeMillis = System.currentTimeMillis();
        flushWrites();
    }

    public void enqueueWrite(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || closed) {
            return;
        }

        if ((long) queuedOutputBytes + bytes.length > config.getClientOutputBufferLimit()) {
            LOGGER.log(Level.WARNING,
                    "Client {0} exceeded output buffer limit ({1} bytes); closing connection",
                    LogSanitizer.sanitize(getRemoteAddressString()),
                    config.getClientOutputBufferLimit());
            close();
            return;
        }

        writeQueue.add(ByteBuffer.wrap(bytes));
        queuedOutputBytes += bytes.length;
        flushWrites();
    }

    /**
     * Flushes pending outbound buffers using zero-copy gathering writes
     * ({@link SocketChannel#write(ByteBuffer[], int, int)}) when multiple buffers are queued.
     */
    private void flushWrites() throws IOException {
        if (closed) {
            return;
        }

        while (!writeQueue.isEmpty()) {
            if (writeQueue.size() == 1) {
                ByteBuffer buffer = writeQueue.peek();
                int remainingBefore = buffer.remaining();
                channel.write(buffer);
                int written = remainingBefore - buffer.remaining();
                queuedOutputBytes = Math.max(0, queuedOutputBytes - written);

                if (buffer.hasRemaining()) {
                    if (key != null && key.isValid()) {
                        key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
                    }
                    return;
                }
                writeQueue.poll();
            } else {
                int batchCount = Math.min(writeQueue.size(), MAX_GATHERING_BATCH);
                ByteBuffer[] batch = new ByteBuffer[batchCount];
                int idx = 0;
                for (ByteBuffer buf : writeQueue) {
                    if (idx >= batchCount) break;
                    batch[idx++] = buf;
                }

                long written = channel.write(batch, 0, batchCount);
                if (written > 0) {
                    queuedOutputBytes = (int) Math.max(0L, queuedOutputBytes - written);
                }

                while (!writeQueue.isEmpty() && !writeQueue.peek().hasRemaining()) {
                    writeQueue.poll();
                }

                if (batch[batchCount - 1].hasRemaining()) {
                    // Socket send buffer full, enable OP_WRITE and yield
                    if (key != null && key.isValid()) {
                        key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
                    }
                    return;
                }
            }
        }

        // All pending writes flushed
        if (key != null && key.isValid()) {
            key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);
        }

        if (quitRequested) {
            close();
        }
    }

    public void requestQuit() {
        this.quitRequested = true;
    }

    private void closeAfterProtocolError(ByteArrayOutputStream batchOut, String message) {
        quitRequested = true;
        if (key != null && key.isValid()) {
            key.interestOps(key.interestOps() & ~SelectionKey.OP_READ);
        }
        byte[] errBytes = RespSerializer.serialize(RespValue.error(message));
        try {
            if (batchOut != null && batchOut.size() > 0) {
                batchOut.write(errBytes);
                enqueueWrite(batchOut.toByteArray());
            } else {
                enqueueWrite(errBytes);
            }
        } catch (IOException ignored) {
            close();
        } finally {
            if (!closed && writeQueue.isEmpty()) {
                close();
            }
        }
    }

    public void close() {
        if (closed) return;
        closed = true;
        discardMulti();
        writeQueue.clear();
        queuedOutputBytes = 0;
        try {
            if (key != null) {
                key.cancel();
            }
            if (channel != null && channel.isOpen()) {
                channel.close();
            }
        } catch (IOException ignored) {}
    }

    public boolean isClosed() {
        return closed;
    }

    public SocketChannel getChannel() {
        return channel;
    }

    public ServerConfig getConfig() {
        return config;
    }

    public long getLastActiveTimeMillis() {
        return lastActiveTimeMillis;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getQueuedOutputBytes() {
        return queuedOutputBytes;
    }

    public String getRemoteAddressString() {
        if (channel == null) {
            return "";
        }
        try {
            var addr = channel.getRemoteAddress();
            return addr != null ? addr.toString() : "";
        } catch (IOException e) {
            return "";
        }
    }

    // --- Transaction helpers ---

    public boolean isInMulti() {
        return inMulti;
    }

    public boolean isMultiDirty() {
        return multiDirty;
    }

    public void enterMulti() {
        this.inMulti = true;
        this.multiDirty = false;
        this.txQueue.clear();
    }

    public void markMultiDirty() {
        this.multiDirty = true;
    }

    public void queueTransactionCommand(RespValue cmd) {
        this.txQueue.add(cmd);
    }

    public List<RespValue> drainTransactionQueue() {
        List<RespValue> copy = new ArrayList<>(txQueue);
        txQueue.clear();
        return copy;
    }

    public void discardMulti() {
        this.inMulti = false;
        this.multiDirty = false;
        this.txQueue.clear();
    }
}
