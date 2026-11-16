package com.jredis.server;

import com.jredis.config.ServerConfig;
import com.jredis.storage.RedisDb;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Background active key expiration manager executing periodic sample sweeps.
 */
public class ExpirationManager {
    private final RedisDb db;
    private final ServerConfig config;
    private ScheduledExecutorService scheduler;

    public ExpirationManager(RedisDb db, ServerConfig config) {
        this.db = db;
        this.config = config;
    }

    public synchronized void start() {
        if (scheduler != null && !scheduler.isShutdown()) {
            return;
        }

        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "jredis-active-expiration");
            t.setDaemon(true);
            return t;
        });

        long interval = Math.max(10, config.getActiveExpireIntervalMs());
        scheduler.scheduleWithFixedDelay(this::runActiveSweep, interval, interval, TimeUnit.MILLISECONDS);
    }

    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    /**
     * Executes the Redis active expiration algorithm:
     * Samples keys with TTL, deletes expired ones, and repeats if > 25% expired.
     */
    void runActiveSweep() {
        int sampleSize = config.getActiveExpireKeySample();
        int iterations = 0;
        int maxIterations = 10;

        while (iterations < maxIterations) {
            int expired = db.activeExpireCycle(sampleSize);
            if (expired == 0 || expired < (sampleSize / 4)) {
                break;
            }
            iterations++;
        }
    }
}
