package com.jredis.server;

import com.jredis.commands.CommandRegistry;
import com.jredis.config.ServerConfig;
import com.jredis.storage.RedisDb;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.ClosedSelectorException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Iterator;
import java.util.Set;

/**
 * High-performance, non-blocking Java NIO event loop server for jredis.
 */
public class JRedisServer {
    private final ServerConfig config;
    private final RedisDb db;
    private final CommandRegistry registry;
    private final ExpirationManager expirationManager;

    private ServerSocketChannel serverChannel;
    private Selector selector;
    private Thread eventLoopThread;
    private volatile boolean running = false;
    private int actualPort = -1;

    public JRedisServer(ServerConfig config) {
        this.config = config != null ? config : new ServerConfig();
        this.db = new RedisDb();
        this.registry = new CommandRegistry();
        this.expirationManager = new ExpirationManager(this.db, this.config);
    }

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }

        selector = Selector.open();
        serverChannel = ServerSocketChannel.open();
        serverChannel.configureBlocking(false);
        serverChannel.setOption(StandardSocketOptions.SO_REUSEADDR, true);
        serverChannel.bind(new InetSocketAddress(config.getHost(), config.getPort()));

        actualPort = serverChannel.socket().getLocalPort();
        serverChannel.register(selector, SelectionKey.OP_ACCEPT);

        expirationManager.start();
        running = true;

        eventLoopThread = new Thread(this::runEventLoop, "jredis-nio-eventloop");
        eventLoopThread.start();
    }

    private void runEventLoop() {
        while (running && selector.isOpen()) {
            try {
                int readyChannels = selector.select(100);
                if (readyChannels == 0) {
                    continue;
                }

                Set<SelectionKey> selectedKeys = selector.selectedKeys();
                Iterator<SelectionKey> iter = selectedKeys.iterator();

                while (iter.hasNext()) {
                    SelectionKey key = iter.next();
                    iter.remove();

                    if (!key.isValid()) {
                        continue;
                    }

                    if (key.isAcceptable()) {
                        handleAccept(key);
                    } else if (key.isReadable()) {
                        ClientConnection conn = (ClientConnection) key.attachment();
                        if (conn != null) {
                            conn.handleRead();
                        }
                    } else if (key.isWritable()) {
                        ClientConnection conn = (ClientConnection) key.attachment();
                        if (conn != null) {
                            conn.handleWrite();
                        }
                    }
                }
            } catch (ClosedSelectorException e) {
                break;
            } catch (Exception e) {
                if (running) {
                    // Log or handle event loop cycle exception
                }
            }
        }
    }

    private void handleAccept(SelectionKey key) throws IOException {
        ServerSocketChannel server = (ServerSocketChannel) key.channel();
        SocketChannel client = server.accept();
        if (client != null) {
            client.configureBlocking(false);
            client.setOption(StandardSocketOptions.TCP_NODELAY, true);
            SelectionKey clientKey = client.register(selector, SelectionKey.OP_READ);
            ClientConnection conn = new ClientConnection(client, clientKey, registry, db);
            clientKey.attach(conn);
        }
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
        }

        if (serverChannel != null && serverChannel.isOpen()) {
            try {
                serverChannel.close();
            } catch (Exception ignored) {}
        }

        if (expirationManager != null) {
            expirationManager.stop();
        }

        if (eventLoopThread != null) {
            try {
                eventLoopThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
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
}
