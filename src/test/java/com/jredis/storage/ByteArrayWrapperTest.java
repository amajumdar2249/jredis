package com.jredis.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class ByteArrayWrapperTest {

    @Test
    @DisplayName("Content-based equality and hashCode")
    void testEqualityAndHashCode() {
        byte[] b1 = new byte[]{1, 2, 3, 0, (byte) 255};
        byte[] b2 = new byte[]{1, 2, 3, 0, (byte) 255};
        byte[] b3 = new byte[]{1, 2, 3, 0, 0};

        ByteArrayWrapper w1 = ByteArrayWrapper.of(b1);
        ByteArrayWrapper w2 = ByteArrayWrapper.of(b2);
        ByteArrayWrapper w3 = ByteArrayWrapper.of(b3);

        assertEquals(w1, w2);
        assertEquals(w1.hashCode(), w2.hashCode());
        assertNotEquals(w1, w3);

        Map<ByteArrayWrapper, String> map = new HashMap<>();
        map.put(w1, "val1");
        assertTrue(map.containsKey(w2));
        assertEquals("val1", map.get(w2));

        Set<ByteArrayWrapper> set = new HashSet<>();
        assertTrue(set.add(w1));
        assertFalse(set.add(w2));
        assertEquals(1, set.size());
    }

    @Test
    @DisplayName("Defensive copying preserves immutability")
    void testDefensiveCopy() {
        byte[] data = new byte[]{10, 20, 30};
        ByteArrayWrapper w = ByteArrayWrapper.of(data);
        data[0] = 99; // mutate external array

        assertEquals(10, w.getData()[0]);
    }

    @Test
    @DisplayName("Comparable implementation")
    void testComparable() {
        ByteArrayWrapper a = ByteArrayWrapper.of("apple");
        ByteArrayWrapper b = ByteArrayWrapper.of("banana");

        assertTrue(a.compareTo(b) < 0);
        assertTrue(b.compareTo(a) > 0);
        assertEquals(0, a.compareTo(ByteArrayWrapper.of("apple")));
    }
}
