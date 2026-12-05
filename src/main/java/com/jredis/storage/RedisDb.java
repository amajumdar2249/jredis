package com.jredis.storage;

import com.jredis.observability.ActiveExpireEvent;
import com.jredis.observability.SlowLog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;

/**
 * In-memory storage database for jredis with passive (lazy) and active expiration.
 * Backed by HashMap<ByteArrayWrapper, RedisObject>, an array-backed ExpireIndex,
 * and an array-backed KeyIndex for O(COUNT) stateless cursor SCAN pagination.
 */
public class RedisDb {
    private static final int OPS_BUCKETS = 10;
    private static final long OPS_BUCKET_NANOS = 100_000_000L; // 100ms per bucket = 1s window

    private final Map<ByteArrayWrapper, RedisObject> store = new HashMap<>();
    private final ExpireIndex expireIndex = new ExpireIndex();
    private final ExpireIndex keyIndex = new ExpireIndex();

    private final AtomicLong totalCommandsProcessed = new AtomicLong(0);
    private final AtomicLong totalKeysExpired = new AtomicLong(0);
    private final AtomicLong keyspaceHits = new AtomicLong(0);
    private final AtomicLong keyspaceMisses = new AtomicLong(0);
    private final long createdAtMillis = System.currentTimeMillis();
    private long currentTimeMillis = 0;

    // 1-second sliding window ops/sec counters (single-threaded event loop)
    private final long[] opsBucketEpoch = new long[OPS_BUCKETS];
    private final long[] opsBucketCounts = new long[OPS_BUCKETS];

    private SlowLog slowLog = new SlowLog(10_000, 128);
    private IntSupplier connectedClientsSupplier = () -> 1;
    private int serverPort = 6379;
    private boolean replaying = false;

    public RedisDb() {}

    public boolean isReplaying() {
        return replaying;
    }

    public void setReplaying(boolean replaying) {
        this.replaying = replaying;
    }

    /**
     * Refreshes the cached timestamp to current wall-clock time once per command or cron tick.
     */
    public void refreshTime() {
        this.currentTimeMillis = System.currentTimeMillis();
    }

    public void clearCachedTime() {
        this.currentTimeMillis = 0;
    }

    public long getCurrentTime() {
        return currentTimeMillis > 0 ? currentTimeMillis : System.currentTimeMillis();
    }

    public void setCurrentTime(long time) {
        this.currentTimeMillis = time;
    }

    /**
     * Retrieves an object by key, triggering passive expiration if it has timed out.
     */
    public RedisObject get(ByteArrayWrapper key) {
        if (key == null) return null;
        RedisObject obj = store.get(key);
        if (obj == null) {
            return null;
        }

        if (!replaying) {
            long now = getCurrentTime();
            if (obj.isExpired(now)) {
                store.remove(key);
                expireIndex.remove(key);
                keyIndex.remove(key);
                totalKeysExpired.incrementAndGet();
                return null;
            }
        }

        return obj;
    }

    public RedisObject get(String key) {
        return key != null ? get(ByteArrayWrapper.of(key)) : null;
    }

    /**
     * Retrieves an object by key and increments {@code keyspace_hits} or {@code keyspace_misses}.
     */
    public RedisObject getWithStats(ByteArrayWrapper key) {
        RedisObject obj = get(key);
        if (obj != null) {
            keyspaceHits.incrementAndGet();
        } else {
            keyspaceMisses.incrementAndGet();
        }
        return obj;
    }

    public void recordKeyspaceHit() {
        keyspaceHits.incrementAndGet();
    }

    public void recordKeyspaceMiss() {
        keyspaceMisses.incrementAndGet();
    }

    /**
     * Puts a key-value object into the store.
     */
    public void put(ByteArrayWrapper key, RedisObject obj) {
        if (key == null || obj == null) return;
        store.put(key, obj);
        keyIndex.add(key);
        if (obj.hasExpiry()) {
            expireIndex.add(key);
        } else {
            expireIndex.remove(key);
        }
    }

    public void put(String key, RedisObject obj) {
        if (key == null || obj == null) return;
        put(ByteArrayWrapper.of(key), obj);
    }

    /**
     * Deletes a single key. Returns true if key existed and was deleted.
     */
    public boolean delete(ByteArrayWrapper key) {
        if (key == null) return false;
        expireIndex.remove(key);
        keyIndex.remove(key);
        RedisObject removed = store.remove(key);
        if (removed == null) {
            return false;
        }
        return !removed.isExpired(getCurrentTime());
    }

    public boolean delete(String key) {
        return key != null && delete(ByteArrayWrapper.of(key));
    }

    /**
     * Deletes multiple keys. Returns count of deleted existing keys.
     */
    public int delete(Collection<?> keys) {
        if (keys == null || keys.isEmpty()) return 0;
        int count = 0;
        for (Object key : keys) {
            if (key instanceof ByteArrayWrapper bw) {
                if (delete(bw)) count++;
            } else if (key instanceof String s) {
                if (delete(s)) count++;
            }
        }
        return count;
    }

    /**
     * Checks if a key exists (passive expiration applied).
     */
    public boolean exists(ByteArrayWrapper key) {
        return get(key) != null;
    }

    public boolean exists(String key) {
        return key != null && exists(ByteArrayWrapper.of(key));
    }

    /**
     * Checks existence of multiple keys. Returns count of existing keys.
     */
    public int exists(Collection<?> keys) {
        if (keys == null || keys.isEmpty()) return 0;
        int count = 0;
        for (Object key : keys) {
            if (key instanceof ByteArrayWrapper bw) {
                if (exists(bw)) count++;
            } else if (key instanceof String s) {
                if (exists(s)) count++;
            }
        }
        return count;
    }

    /**
     * Returns count of keys in the database.
     * Note: Per Redis DBSIZE semantics, this includes not-yet-evicted expired keys in O(1).
     */
    public int size() {
        return store.size();
    }

    /**
     * Clears all keys from the database, expire index, and key index.
     */
    public void flushDb() {
        store.clear();
        expireIndex.clear();
        keyIndex.clear();
    }

    /**
     * Returns unmodifiable view of stored keys.
     */
    public Set<ByteArrayWrapper> keySet() {
        return Collections.unmodifiableSet(store.keySet());
    }

    /**
     * Returns the array-backed key index for O(COUNT) cursor-based SCAN pagination.
     */
    public ExpireIndex getKeyIndex() {
        return keyIndex;
    }

    /**
     * Purges all expired keys from the database (e.g. immediately after AOF replay completes).
     */
    public int purgeAllExpired(long now) {
        if (expireIndex.isEmpty()) {
            return 0;
        }
        List<ByteArrayWrapper> expiredKeys = new ArrayList<>();
        for (int i = 0; i < expireIndex.size(); i++) {
            ByteArrayWrapper key = expireIndex.get(i);
            if (key == null) continue;
            RedisObject obj = store.get(key);
            if (obj == null || obj.isExpired(now)) {
                expiredKeys.add(key);
            }
        }
        int purged = 0;
        for (ByteArrayWrapper key : expiredKeys) {
            expireIndex.remove(key);
            RedisObject obj = store.get(key);
            if (obj != null && obj.isExpired(now)) {
                store.remove(key);
                keyIndex.remove(key);
                totalKeysExpired.incrementAndGet();
                purged++;
            }
        }
        return purged;
    }

    /**
     * Active expiration cycle driven from the event loop:
     * Samples keys from the expire index, deletes expired ones, and repeats
     * if > 25% expired, time-boxed via monotonic {@code System.nanoTime()} to at most maxDurationMs (default 25 ms).
     */
    public int activeExpireCycle(int sampleSize) {
        return activeExpireCycle(sampleSize, 25);
    }

    public int activeExpireCycle(int sampleSize, long maxDurationMs) {
        if (expireIndex.isEmpty()) {
            return 0;
        }

        ActiveExpireEvent jfrEvent = new ActiveExpireEvent();
        boolean jfrEnabled = jfrEvent.isEnabled();
        if (jfrEnabled) {
            jfrEvent.begin();
        }

        long startNanos = System.nanoTime();
        long maxDurationNanos = Math.max(0L, maxDurationMs) * 1_000_000L;
        long now = System.currentTimeMillis();
        this.currentTimeMillis = now;
        int totalExpired = 0;
        boolean timedOut = false;

        try {
            while (!expireIndex.isEmpty()) {
                int currentSampleSize = Math.min(sampleSize, expireIndex.size());
                if (currentSampleSize <= 0) {
                    break;
                }

                int expiredInBatch = 0;
                int startIndex = ThreadLocalRandom.current().nextInt(expireIndex.size());
                List<ByteArrayWrapper> sample = new ArrayList<>(currentSampleSize);
                for (int i = 0; i < currentSampleSize; i++) {
                    int idx = (startIndex + i) % expireIndex.size();
                    sample.add(expireIndex.get(idx));
                }

                for (ByteArrayWrapper key : sample) {
                    if (key == null) continue;
                    RedisObject obj = store.get(key);
                    if (obj == null) {
                        expireIndex.remove(key);
                        keyIndex.remove(key);
                        continue;
                    }
                    if (obj.isExpired(now)) {
                        store.remove(key);
                        expireIndex.remove(key);
                        keyIndex.remove(key);
                        expiredInBatch++;
                        totalExpired++;
                        totalKeysExpired.incrementAndGet();
                    }
                }

                if (expiredInBatch * 4 <= currentSampleSize) {
                    break;
                }

                if (System.nanoTime() - startNanos >= maxDurationNanos) {
                    timedOut = true;
                    break;
                }
                now = System.currentTimeMillis();
                this.currentTimeMillis = now;
            }
        } finally {
            clearCachedTime();
            if (jfrEnabled) {
                jfrEvent.expiredCount = totalExpired;
                jfrEvent.durationMicros = (System.nanoTime() - startNanos) / 1_000L;
                jfrEvent.timedOut = timedOut;
                jfrEvent.commit();
            }
        }

        return totalExpired;
    }

    public void incrementCommandsProcessed() {
        totalCommandsProcessed.incrementAndGet();
        long bucketEpoch = Math.floorDiv(System.nanoTime(), OPS_BUCKET_NANOS);
        int slot = (int) Math.floorMod(bucketEpoch, OPS_BUCKETS);
        if (opsBucketEpoch[slot] != bucketEpoch) {
            opsBucketEpoch[slot] = bucketEpoch;
            opsBucketCounts[slot] = 1L;
        } else {
            opsBucketCounts[slot]++;
        }
    }

    public long getTotalCommandsProcessed() {
        return totalCommandsProcessed.get();
    }

    public long getInstantaneousOpsPerSec() {
        long currentEpoch = Math.floorDiv(System.nanoTime(), OPS_BUCKET_NANOS);
        long sum = 0L;
        for (int i = 0; i < OPS_BUCKETS; i++) {
            long diff = currentEpoch - opsBucketEpoch[i];
            if (diff >= 0 && diff < OPS_BUCKETS) {
                sum += opsBucketCounts[i];
            }
        }
        return sum;
    }

    public long getTotalKeysExpired() {
        return totalKeysExpired.get();
    }

    public long getKeyspaceHits() {
        return keyspaceHits.get();
    }

    public long getKeyspaceMisses() {
        return keyspaceMisses.get();
    }

    public long getCreatedAtMillis() {
        return createdAtMillis;
    }

    public long getUptimeSeconds() {
        return (System.currentTimeMillis() - createdAtMillis) / 1000;
    }

    public ExpireIndex getExpireIndex() {
        return expireIndex;
    }

    public SlowLog getSlowLog() {
        return slowLog;
    }

    public void setSlowLog(SlowLog slowLog) {
        this.slowLog = slowLog != null ? slowLog : new SlowLog(10_000, 128);
    }

    public int getConnectedClientsCount() {
        return connectedClientsSupplier.getAsInt();
    }

    public void setConnectedClientsSupplier(IntSupplier connectedClientsSupplier) {
        this.connectedClientsSupplier = connectedClientsSupplier != null ? connectedClientsSupplier : () -> 1;
    }

    public int getServerPort() {
        return serverPort;
    }

    public void setServerPort(int serverPort) {
        this.serverPort = serverPort;
    }
}
