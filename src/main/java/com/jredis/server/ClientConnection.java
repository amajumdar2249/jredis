package com.jredis.server;

import com.jredis.commands.CommandRegistry;
import com.jredis.protocol.RespParser;
import com.jredis.protocol.RespSerializer;
import com.jredis.protocol.RespValue;
import com.jredis.storage.RedisDb;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Queue;

/**
 * Encapsulates the state and non-blocking I/O operations of a connected client.
 */
public class ClientConnection {
    private final SocketChannel channel;
    private final SelectionKey key;
    private final CommandRegistry registry;
    private final RedisDb db;

    private ByteBuffer readBuffer = ByteBuffer.allocate(64 * 1024);
    private final Queue<ByteBuffer> writeQueue = new ArrayDeque<>();
    private boolean quitRequested = false;
    private boolean closed = false;

    public ClientConnection(SocketChannel channel, SelectionKey key, CommandRegistry registry, RedisDb db) {
        this.channel = channel;
        this.key = key;
        this.registry = registry;
        this.db = db;
    }

    /**
     * Reads available bytes from the socket channel and executes parsed commands.
     */
    public void handleRead() throws IOException {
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

        java.io.ByteArrayOutputStream batchOut = new java.io.ByteArrayOutputStream();
        while (readBuffer.hasRemaining()) {
            RespValue cmd = RespParser.parse(readBuffer);
            if (cmd == null) {
                // Incomplete packet in buffer, await more data
                break;
            }

            RespValue response = registry.execute(this, db, cmd);
            byte[] respBytes = RespSerializer.serialize(response);
            batchOut.write(respBytes);

            if (quitRequested) {
                break;
            }
        }

        if (batchOut.size() > 0) {
            enqueueWrite(batchOut.toByteArray());
        }

        // Prepare buffer for subsequent reads
        if (readBuffer.position() == 0 && readBuffer.limit() == readBuffer.capacity()) {
            // Buffer is completely full and could not parse a complete token: expand buffer
            ByteBuffer expanded = ByteBuffer.allocate(readBuffer.capacity() * 2);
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
        flushWrites();
    }

    public void enqueueWrite(byte[] bytes) throws IOException {
        writeQueue.add(ByteBuffer.wrap(bytes));
        flushWrites();
    }

    private void flushWrites() throws IOException {
        while (!writeQueue.isEmpty()) {
            ByteBuffer buffer = writeQueue.peek();
            channel.write(buffer);

            if (buffer.hasRemaining()) {
                // Socket send buffer full, enable OP_WRITE and yield
                key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
                return;
            }
            writeQueue.poll();
        }

        // All pending writes flushed
        key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);

        if (quitRequested) {
            close();
        }
    }

    public void requestQuit() {
        this.quitRequested = true;
    }

    public void close() {
        if (closed) return;
        closed = true;
        try {
            key.cancel();
            if (channel.isOpen()) {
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
}
