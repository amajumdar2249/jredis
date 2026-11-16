package com.jredis.storage;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory storage database for jredis with passive (lazy) and active expiration.
 */
public class RedisDb {
    private final Map<String, RedisObject> store = new ConcurrentHashMap<>();
    private final AtomicLong totalCommandsProcessed = new AtomicLong(0);
    private final AtomicLong totalKeysExpired = new AtomicLong(0);
    private final long createdAtMillis = System.currentTimeMillis();

    public RedisDb() {}

    /**
     * Retrieves an object by key, triggering passive expiration if it has timed out.
     */
    public RedisObject get(String key) {
        if (key == null) return null;
        RedisObject obj = store.get(key);
        if (obj == null) {
            return null;
        }

        long now = System.currentTimeMillis();
        if (obj.isExpired(now)) {
            store.remove(key, obj);
            totalKeysExpired.incrementAndGet();
            return null;
        }

        return obj;
    }

    /**
     * Puts a key-value object into the store.
     */
    public void put(String key, RedisObject obj) {
        if (key == null || obj == null) return;
        store.put(key, obj);
    }

    /**
     * Deletes a single key. Returns true if key existed and was deleted.
     */
    public boolean delete(String key) {
        if (key == null) return false;
        RedisObject removed = store.remove(key);
        if (removed == null) {
            return false;
        }
        // If it was already expired, it conceptually didn't exist
        return !removed.isExpired(System.currentTimeMillis());
    }

    /**
     * Deletes multiple keys. Returns count of deleted existing keys.
     */
    public int delete(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) return 0;
        int count = 0;
        for (String key : keys) {
            if (delete(key)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Checks if a key exists (passive expiration applied).
     */
    public boolean exists(String key) {
        return get(key) != null;
    }

    /**
     * Checks existence of multiple keys. Returns count of existing keys.
     */
    public int exists(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) return 0;
        int count = 0;
        for (String key : keys) {
            if (exists(key)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Returns count of active (non-expired) keys in the database.
     */
    public int size() {
        cleanExpiredKeys();
        return store.size();
    }

    /**
     * Clears all keys from the database.
     */
    public void flushDb() {
        store.clear();
    }

    /**
     * Returns all active non-expired keys.
     */
    public Set<String> keySet() {
        cleanExpiredKeys();
        return Collections.unmodifiableSet(new HashSet<>(store.keySet()));
    }

    /**
     * Runs passive sweep on all keys to clean expired ones.
     */
    public void cleanExpiredKeys() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, RedisObject>> it = store.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, RedisObject> entry = it.next();
            if (entry.getValue().isExpired(now)) {
                it.remove();
                totalKeysExpired.incrementAndGet();
            }
        }
    }

    /**
     * Active expiration cycle: samples up to sampleSize keys that have TTL set.
     * Removes expired ones. Returns number of keys expired in this cycle.
     */
    public int activeExpireCycle(int sampleSize) {
        if (store.isEmpty()) return 0;

        long now = System.currentTimeMillis();
        List<Map.Entry<String, RedisObject>> candidates = new ArrayList<>(sampleSize);

        // Collect keys that have an expiration configured
        for (Map.Entry<String, RedisObject> entry : store.entrySet()) {
            if (entry.getValue().hasExpiry()) {
                candidates.add(entry);
                if (candidates.size() >= sampleSize) {
                    break;
                }
            }
        }

        if (candidates.isEmpty()) return 0;

        int expiredCount = 0;
        for (Map.Entry<String, RedisObject> entry : candidates) {
            if (entry.getValue().isExpired(now)) {
                if (store.remove(entry.getKey(), entry.getValue())) {
                    expiredCount++;
                    totalKeysExpired.incrementAndGet();
                }
            }
        }

        return expiredCount;
    }

    public void incrementCommandsProcessed() {
        totalCommandsProcessed.incrementAndGet();
    }

    public long getTotalCommandsProcessed() {
        return totalCommandsProcessed.get();
    }

    public long getTotalKeysExpired() {
        return totalKeysExpired.get();
    }

    public long getCreatedAtMillis() {
        return createdAtMillis;
    }

    public long getUptimeSeconds() {
        return (System.currentTimeMillis() - createdAtMillis) / 1000;
    }
}
