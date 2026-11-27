package com.jredis.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class ExpireIndexTest {

    @Test
    @DisplayName("O(1) addition, swap-remove, and membership tracking")
    void testAddAndSwapRemove() {
        ExpireIndex index = new ExpireIndex();
        assertTrue(index.isEmpty());
        assertEquals(0, index.size());

        ByteArrayWrapper k1 = ByteArrayWrapper.of("k1");
        ByteArrayWrapper k2 = ByteArrayWrapper.of("k2");
        ByteArrayWrapper k3 = ByteArrayWrapper.of("k3");
        ByteArrayWrapper k4 = ByteArrayWrapper.of("k4");

        index.add(k1);
        index.add(k2);
        index.add(k3);
        index.add(k4);

        assertEquals(4, index.size());
        assertTrue(index.contains(k1));
        assertTrue(index.contains(k2));
        assertTrue(index.contains(k3));
        assertTrue(index.contains(k4));

        // Duplicate add is a no-op
        index.add(k2);
        assertEquals(4, index.size());

        // Remove middle element (triggers swap-remove)
        index.remove(k2);
        assertEquals(3, index.size());
        assertFalse(index.contains(k2));
        assertTrue(index.contains(k1));
        assertTrue(index.contains(k3));
        assertTrue(index.contains(k4));

        // Remove last element
        index.remove(k4);
        assertEquals(2, index.size());
        assertFalse(index.contains(k4));

        // Remove first element
        index.remove(k1);
        assertEquals(1, index.size());
        assertFalse(index.contains(k1));
        assertTrue(index.contains(k3));

        // Remove remaining
        index.remove(k3);
        assertEquals(0, index.size());
        assertTrue(index.isEmpty());

        // Remove non-existent is a safe no-op
        index.remove(ByteArrayWrapper.of("missing"));
        assertEquals(0, index.size());
    }

    @Test
    @DisplayName("O(1) random key sampling")
    void testRandomSampling() {
        ExpireIndex index = new ExpireIndex();
        assertNull(index.getRandomKey());

        for (int i = 0; i < 50; i++) {
            index.add(ByteArrayWrapper.of("key_" + i));
        }

        Set<ByteArrayWrapper> sampled = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            ByteArrayWrapper k = index.getRandomKey();
            assertNotNull(k);
            sampled.add(k);
        }

        // Sampling 200 times across 50 keys should touch multiple distinct keys
        assertTrue(sampled.size() > 10, "Random sampling should distribute across keys");
    }

    @Test
    @DisplayName("Clear resets the index")
    void testClear() {
        ExpireIndex index = new ExpireIndex();
        index.add(ByteArrayWrapper.of("a"));
        index.add(ByteArrayWrapper.of("b"));
        assertEquals(2, index.size());

        index.clear();
        assertEquals(0, index.size());
        assertTrue(index.isEmpty());
        assertNull(index.getRandomKey());
    }
}
