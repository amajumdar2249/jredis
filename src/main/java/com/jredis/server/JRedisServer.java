package com.jredis.server;

import com.jredis.commands.CommandRegistry;
import com.jredis.config.ServerConfig;
import com.jredis.observability.SlowLog;
import com.jredis.persistence.AofManager;
import com.jredis.storage.RedisDb;
import com.jredis.util.LogSanitizer;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.CancelledKeyException;
import java.nio.channels.ClosedSelectorException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Set;

/**
 * High-performance, non-blocking Java NIO single-threaded event loop server for jredis.
 * Owns the Selector, sockets, data store, active expiration, and optional AOF persistence.
 */
public class JRedisServer {
    private static final Logger LOGGER = System.getLogger(JRedisServer.class.getName());

    private final ServerConfig config;
    private final RedisDb db;
    private final CommandRegistry registry;
    private AofManager aofManager;

    private ServerSocketChannel serverChannel;
    private Selector selector;
    private Thread eventLoopThread;
    private volatile boolean running = false;
    private int actualPort = -1;

    public JRedisServer(ServerConfig config) {
        this.config = config != null ? config : new ServerConfig();
        this.db = new RedisDb();
        this.db.setSlowLog(new SlowLog(this.config.getSlowlogLogSlowerThan(), this.config.getSlowlogMaxLen()));
        this.db.setConnectedClientsSupplier(this::getConnectedClientCount);
        this.db.setServerPort(this.config.getPort());
        this.registry = new CommandRegistry();
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }

        try {
            if (config.isAppendOnly()) {
                Path aofPath = Path.of(config.getDir(), config.getAppendFilename());
                aofManager = new AofManager(aofPath, config.getAppendFsync(), config.isAofLoadTruncated());
                int replayed = aofManager.openAndReplay(
                        db,
                        registry,
                        config.getMaxBulkLength(),
                        config.getMaxMultiBulkCount(),
                        config.getMaxInlineLength()
                );
                registry.setAofManager(aofManager);
                LOGGER.log(Level.INFO, "Loaded AOF from {0} ({1} commands replayed)",
                        LogSanitizer.sanitize(aofPath.toString()), replayed);
            }

            selector = Selector.open();
            serverChannel = ServerSocketChannel.open();
            serverChannel.configureBlocking(false);
            serverChannel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
            serverChannel.bind(new InetSocketAddress(config.getHost(), config.getPort()));

            actualPort = serverChannel.socket().getLocalPort();
            db.setServerPort(actualPort);
            serverChannel.register(selector, SelectionKey.OP_ACCEPT);

            running = true;

            eventLoopThread = new Thread(this::runEventLoop, "jredis-nio-eventloop");
            eventLoopThread.start();
        } catch (Throwable t) {
            cleanupStartupResources();
            throw t;
        }
    }

    private void cleanupStartupResources() {
        running = false;
        if (serverChannel != null) {
            try {
                serverChannel.close();
            } catch (Exception ignored) {}
            serverChannel = null;
        }
        if (selector != null) {
            try {
                selector.close();
            } catch (Exception ignored) {}
            selector = null;
        }
        if (aofManager != null) {
            try {
                aofManager.close();
            } catch (Exception ignored) {}
            aofManager = null;
            registry.setAofManager(null);
        }
    }

    private void runEventLoop() {
        long cronIntervalNanos = Math.max(10L, config.getActiveExpireIntervalMs()) * 1_000_000L;
        long lastCronNanos = System.nanoTime();

        while (running && selector.isOpen()) {
            try {
                long nowNanos = System.nanoTime();
                long elapsedNanos = nowNanos - lastCronNanos;
                long remainingMs = Math.max(1L, Math.min(100L, (cronIntervalNanos - elapsedNanos) / 1_000_000L));
                int readyChannels = selector.select(remainingMs);

                if (readyChannels > 0) {
                    Set<SelectionKey> selectedKeys = selector.selectedKeys();
                    Iterator<SelectionKey> iter = selectedKeys.iterator();

                    while (iter.hasNext()) {
                        SelectionKey key = iter.next();
                        iter.remove();

                        if (!key.isValid()) {
                            continue;
                        }

                        try {
                            if (key.isAcceptable()) {
                                handleAccept(key);
                            } else {
                                ClientConnection conn = (ClientConnection) key.attachment();
                                if (conn != null) {
                                    if (key.isValid() && key.isReadable()) {
                                        conn.handleRead();
                                    }
                                    if (key.isValid() && key.isWritable()) {
                                        conn.handleWrite();
                                    }
                                }
                            }
                        } catch (CancelledKeyException | IOException e) {
                            if (key.attachment() instanceof ClientConnection conn) {
                                conn.close();
                            }
                        }
                    }
                }

                // Server cron tick inside the single-threaded event loop (monotonic clock)
                nowNanos = System.nanoTime();
                if (nowNanos - lastCronNanos >= cronIntervalNanos) {
                    serverCron(System.currentTimeMillis(), nowNanos);
                    lastCronNanos = nowNanos;
                }
            } catch (ClosedSelectorException e) {
                break;
            } catch (Exception e) {
                if (running) {
                    LOGGER.log(Level.ERROR, "Unexpected event loop exception: {0}",
                            LogSanitizer.sanitize(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
                }
            }
        }
    }

    /**
     * Periodic cron tick running on the event loop thread:
     * 1. Active key expiration (time-budgeted to 25ms)
     * 2. AOF everysec fsync
     * 3. Client idle timeout eviction
     */
    private void serverCron(long nowMillis, long nowNanos) {
        db.activeExpireCycle(config.getActiveExpireKeySample(), 25);

        if (aofManager != null) {
            aofManager.maybeFsyncEverySec(nowNanos);
        }

        long idleTimeoutMs = config.getIdleTimeoutSeconds() * 1000L;
        if (idleTimeoutMs > 0 && selector != null && selector.isOpen()) {
            for (SelectionKey key : selector.keys()) {
                if (key.attachment() instanceof ClientConnection conn) {
                    if (!conn.isClosed() && (nowMillis - conn.getLastActiveTimeMillis() > idleTimeoutMs)) {
                        conn.close();
                    }
                }
            }
        }
    }

    private void handleAccept(SelectionKey key) throws IOException {
        ServerSocketChannel server = (ServerSocketChannel) key.channel();
        SocketChannel client = server.accept();
        if (client == null) {
            return;
        }

        SelectionKey clientKey = null;
        try {
            // maxclients limit check
            if (getConnectedClientCount() >= config.getMaxClients()) {
                ByteBuffer err = ByteBuffer.wrap("-ERR max number of clients reached\r\n".getBytes(StandardCharsets.US_ASCII));
                client.write(err);
                client.close();
                return;
            }

            // Protected mode check
            var remoteAddr = client.socket().getInetAddress();
            boolean isLoopback = remoteAddr != null && remoteAddr.isLoopbackAddress();
            if (config.isProtectedMode() && !isLoopback) {
                ByteBuffer err = ByteBuffer.wrap("-DENIED Redis is running in protected mode\r\n".getBytes(StandardCharsets.US_ASCII));
                client.write(err);
                client.close();
                return;
            }

            client.configureBlocking(false);
            client.setOption(StandardSocketOptions.TCP_NODELAY, true);
            clientKey = client.register(selector, SelectionKey.OP_READ);
            ClientConnection conn = new ClientConnection(client, clientKey, registry, db, config);
            clientKey.attach(conn);
        } catch (IOException | RuntimeException e) {
            if (clientKey != null) {
                clientKey.cancel();
            }
            try {
                if (client.isOpen()) {
                    client.close();
                }
            } catch (IOException ignored) {}
        }
    }

    public int getConnectedClientCount() {
        int count = 0;
        if (selector != null && selector.isOpen()) {
            for (SelectionKey key : selector.keys()) {
                if (key.attachment() instanceof ClientConnection conn && !conn.isClosed()) {
                    count++;
                }
            }
        }
        return count;
    }

    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;

        if (selector != null) {
            try {
                selector.wakeup();
            } catch (Exception ignored) {}
        }

        if (eventLoopThread != null && Thread.currentThread() != eventLoopThread) {
            try {
                eventLoopThread.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (eventLoopThread.isAlive()) {
                LOGGER.log(Level.WARNING, "Event loop thread did not terminate within timeout; forcing channel cleanup");
            }
        }
        eventLoopThread = null;

        if (selector != null && selector.isOpen()) {
            for (SelectionKey key : selector.keys()) {
                try {
                    if (key.attachment() instanceof ClientConnection conn) {
                        conn.close();
                    }
                    key.cancel();
                    if (key.channel().isOpen()) {
                        key.channel().close();
                    }
                } catch (Exception ignored) {}
            }
            try {
                selector.close();
            } catch (Exception ignored) {}
            selector = null;
        }

        if (serverChannel != null && serverChannel.isOpen()) {
            try {
                serverChannel.close();
            } catch (Exception ignored) {}
        }
        serverChannel = null;

        if (aofManager != null) {
            try {
                aofManager.close();
            } catch (IOException e) {
                LOGGER.log(Level.ERROR, "Error closing AOF manager: {0}", LogSanitizer.sanitize(e.getMessage()));
            } finally {
                aofManager = null;
                registry.setAofManager(null);
            }
        }
    }

    public boolean isRunning() {
        return running;
    }

    public int getActualPort() {
        return actualPort;
    }

    public ServerConfig getConfig() {
        return config;
    }

    public RedisDb getDb() {
        return db;
    }

    public CommandRegistry getRegistry() {
        return registry;
    }

    public AofManager getAofManager() {
        return aofManager;
    }
}
