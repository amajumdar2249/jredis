package com.jredis.storage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Encapsulates an in-memory Redis value object with associated type metadata and TTL.
 */
public class RedisObject {
    private final DataType type;
    private final Object data;
    private volatile long expireAtMillis = -1; // -1 means no TTL

    public RedisObject(DataType type, Object data) {
        this.type = type;
        this.data = data;
    }

    public static RedisObject ofString(byte[] bytes) {
        return new RedisObject(DataType.STRING, Arrays.copyOf(bytes, bytes.length));
    }

    public static RedisObject ofString(String str) {
        return ofString(str.getBytes(StandardCharsets.UTF_8));
    }

    public static RedisObject ofList() {
        return new RedisObject(DataType.LIST, new ArrayDeque<byte[]>());
    }

    public static RedisObject ofHash() {
        return new RedisObject(DataType.HASH, new HashMap<ByteArrayWrapper, byte[]>());
    }

    public static RedisObject ofSet() {
        return new RedisObject(DataType.SET, new LinkedHashSet<ByteArrayWrapper>());
    }

    public DataType getType() {
        return type;
    }

    public Object getData() {
        return data;
    }

    public byte[] asStringBytes() {
        if (type != DataType.STRING) {
            return null;
        }
        return (byte[]) data;
    }

    public String asString() {
        byte[] bytes = asStringBytes();
        return bytes != null ? new String(bytes, StandardCharsets.UTF_8) : null;
    }

    @SuppressWarnings("unchecked")
    public Deque<byte[]> asList() {
        if (type != DataType.LIST) {
            return null;
        }
        return (Deque<byte[]>) data;
    }

    @SuppressWarnings("unchecked")
    public Map<ByteArrayWrapper, byte[]> asHash() {
        if (type != DataType.HASH) {
            return null;
        }
        return (Map<ByteArrayWrapper, byte[]>) data;
    }

    @SuppressWarnings("unchecked")
    public Set<ByteArrayWrapper> asSet() {
        if (type != DataType.SET) {
            return null;
        }
        return (Set<ByteArrayWrapper>) data;
    }

    public boolean isExpired(long now) {
        return expireAtMillis > 0 && now >= expireAtMillis;
    }

    public long getExpireAtMillis() {
        return expireAtMillis;
    }

    public void setExpireAtMillis(long expireAtMillis) {
        this.expireAtMillis = expireAtMillis;
    }

    public boolean hasExpiry() {
        return expireAtMillis > 0;
    }

    public boolean persist() {
        if (expireAtMillis > 0) {
            expireAtMillis = -1;
            return true;
        }
        return false;
    }

    public long getTtlSeconds(long now) {
        if (expireAtMillis <= 0) {
            return -1;
        }
        if (now >= expireAtMillis) {
            return -2;
        }
        // Round up to nearest second like Redis
        return Math.max(0, (expireAtMillis - now + 999) / 1000);
    }

    public long getTtlMillis(long now) {
        if (expireAtMillis <= 0) {
            return -1;
        }
        if (now >= expireAtMillis) {
            return -2;
        }
        return Math.max(0, expireAtMillis - now);
    }
}
