package com.jredis;

import com.jredis.config.ServerConfig;
import com.jredis.server.JRedisServer;
import java.io.IOException;

/**
 * Entry point for jredis server.
 */
public class Main {
    private static final String BANNER = """
             _          _ _     \s
            (_)        | (_)    \s
             _ _ __ ___| |_ ___ \s
            | | '__/ _ \\ | / __|\s
            | | | |  __/ | \\__ \\\s
            | |_|  \\___|_|_|___/\s
           _/ |                 \s
          |__/                  \s
          jredis - Lightweight Redis Engine in Java 21 NIO
        """;

    public static void main(String[] args) {
        System.out.println(BANNER);

        ServerConfig config = ServerConfig.parse(args);
        JRedisServer server = new JRedisServer(config);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n[jredis] Gracefully shutting down...");
            server.stop();
            System.out.println("[jredis] Shutdown complete. Goodbye!");
        }, "jredis-shutdown"));

        try {
            server.start();
            System.out.printf("[jredis] Server started successfully on %s:%d (Java %s)%n",
                    config.getHost(), server.getActualPort(), System.getProperty("java.version"));
            System.out.println("[jredis] Ready to accept Redis client connections.");
        } catch (IOException e) {
            System.err.printf("[jredis] Failed to start server on %s:%d: %s%n",
                    config.getHost(), config.getPort(), e.getMessage());
            System.exit(1);
        }
    }
}
