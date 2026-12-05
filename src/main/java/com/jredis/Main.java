package com.jredis;

import com.jredis.config.ServerConfig;
import com.jredis.server.JRedisServer;
import com.jredis.util.LogSanitizer;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;

/**
 * Entry point for jredis server.
 */
public class Main {
    private static final Logger LOGGER = System.getLogger(Main.class.getName());

    private static final String BANNER = """
             _          _ _     \s
            (_)        | (_)    \s
             _ _ __ ___| |_ ___ \s
            | | '__/ _ \\ | / __|\s
            | | | |  __/ | \\__ \\\s
            | |_|  \\___|_|_|___/\s
           _/ |                 \s
          |__/                  \s
          jredis - Lightweight Redis Engine in Java 25 NIO
        """;

    public static void main(String[] args) {
        System.out.println(BANNER);

        ServerConfig config;
        try {
            config = ServerConfig.parse(args);
        } catch (IllegalArgumentException e) {
            String sanitized = LogSanitizer.sanitize(e.getMessage());
            LOGGER.log(Level.ERROR, "Invalid server configuration: {0}", sanitized);
            System.err.println("Error: " + sanitized);
            System.exit(1);
            return;
        }
        JRedisServer server = new JRedisServer(config);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            LOGGER.log(Level.INFO, "Gracefully shutting down jredis...");
            server.stop();
            LOGGER.log(Level.INFO, "Shutdown complete.");
        }, "jredis-shutdown"));

        try {
            server.start();
            System.out.printf("[jredis] Server started successfully on %s:%d (Java %s)%n",
                    LogSanitizer.sanitize(config.getHost()),
                    server.getActualPort(),
                    System.getProperty("java.version"));
            System.out.println("[jredis] Ready to accept Redis client connections.");
        } catch (IOException e) {
            LOGGER.log(Level.ERROR, "Failed to start server on {0}:{1}: {2}",
                    LogSanitizer.sanitize(config.getHost()),
                    config.getPort(),
                    LogSanitizer.sanitize(e.getMessage()));
            System.exit(1);
        }
    }
}
