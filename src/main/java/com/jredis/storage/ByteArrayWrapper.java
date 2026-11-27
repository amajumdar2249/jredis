package com.jredis.storage;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Binary-safe wrapper around byte[] with content-based equals, hashCode, and comparison.
 * Allows arbitrary binary data to be safely used as keys in HashMaps and Sets.
 */
public final class ByteArrayWrapper implements Comparable<ByteArrayWrapper> {
    private final byte[] data;
    private final int hashCode;

    public ByteArrayWrapper(byte[] data) {
        if (data == null) {
            throw new IllegalArgumentException("Data cannot be null");
        }
        this.data = Arrays.copyOf(data, data.length);
        this.hashCode = Arrays.hashCode(this.data);
    }

    public static ByteArrayWrapper of(byte[] data) {
        return new ByteArrayWrapper(data);
    }

    public static ByteArrayWrapper of(String str) {
        if (str == null) {
            throw new IllegalArgumentException("String cannot be null");
        }
        return new ByteArrayWrapper(str.getBytes(StandardCharsets.UTF_8));
    }

    public byte[] getData() {
        return Arrays.copyOf(data, data.length);
    }

    public byte[] getRawData() {
        return data;
    }

    public String asString() {
        return new String(data, StandardCharsets.UTF_8);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ByteArrayWrapper other)) return false;
        if (this.hashCode != other.hashCode) return false;
        return Arrays.equals(this.data, other.data);
    }

    @Override
    public int hashCode() {
        return hashCode;
    }

    @Override
    public int compareTo(ByteArrayWrapper o) {
        return Arrays.compare(this.data, o.data);
    }

    @Override
    public String toString() {
        return asString();
    }
}
