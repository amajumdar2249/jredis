package com.jredis.storage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Array-backed set supporting O(1) addition, O(1) swap-remove, and O(1) random key sampling.
 * Used for active expiration of keys with TTL inside the single-threaded event loop.
 */
public class ExpireIndex {
    private final ArrayList<ByteArrayWrapper> list = new ArrayList<>();
    private final Map<ByteArrayWrapper, Integer> indexMap = new HashMap<>();

    public void add(ByteArrayWrapper key) {
        if (key == null) return;
        if (!indexMap.containsKey(key)) {
            indexMap.put(key, list.size());
            list.add(key);
        }
    }

    public void remove(ByteArrayWrapper key) {
        if (key == null) return;
        Integer idx = indexMap.remove(key);
        if (idx == null) {
            return;
        }

        int lastIdx = list.size() - 1;
        if (idx != lastIdx) {
            ByteArrayWrapper lastKey = list.get(lastIdx);
            list.set(idx, lastKey);
            indexMap.put(lastKey, idx);
        }
        list.remove(lastIdx);
    }

    public boolean contains(ByteArrayWrapper key) {
        return key != null && indexMap.containsKey(key);
    }

    public int size() {
        return list.size();
    }

    public boolean isEmpty() {
        return list.isEmpty();
    }

    public void clear() {
        list.clear();
        indexMap.clear();
    }

    /**
     * Returns a random key from the index in O(1) time, or null if empty.
     */
    public ByteArrayWrapper getRandomKey() {
        if (list.isEmpty()) {
            return null;
        }
        int idx = ThreadLocalRandom.current().nextInt(list.size());
        return list.get(idx);
    }

    public ByteArrayWrapper get(int index) {
        if (index < 0 || index >= list.size()) {
            return null;
        }
        return list.get(index);
    }
}
