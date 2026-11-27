package com.jredis.protocol;

import com.jredis.storage.ByteArrayWrapper;
import com.jredis.util.RedisNumbers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable representation of a RESP (Redis Serialization Protocol) value.
 */
public final class RespValue {
    private final RespType type;
    private final Object value; // String for simple string/error, Long for integer, byte[] for bulk string, List<RespValue> for array
    private final boolean isNull;

    private static final RespValue OK = new RespValue(RespType.SIMPLE_STRING, "OK", false);
    private static final RespValue PONG = new RespValue(RespType.SIMPLE_STRING, "PONG", false);
    private static final RespValue NULL_BULK = new RespValue(RespType.BULK_STRING, null, true);
    private static final RespValue NULL_ARRAY = new RespValue(RespType.ARRAY, null, true);
    private static final RespValue EMPTY_ARRAY = new RespValue(RespType.ARRAY, Collections.emptyList(), false);
    private static final RespValue WRONG_TYPE = new RespValue(RespType.ERROR, "WRONGTYPE Operation against a key holding the wrong kind of value", false);

    private RespValue(RespType type, Object value, boolean isNull) {
        this.type = type;
        this.value = value;
        this.isNull = isNull;
    }

    public static RespValue ok() {
        return OK;
    }

    public static RespValue pong() {
        return PONG;
    }

    public static RespValue simpleString(String val) {
        return new RespValue(RespType.SIMPLE_STRING, val == null ? "" : val, false);
    }

    public static RespValue error(String msg) {
        return new RespValue(RespType.ERROR, msg == null ? "ERR" : msg, false);
    }

    public static RespValue wrongType() {
        return WRONG_TYPE;
    }

    public static RespValue integer(long val) {
        return new RespValue(RespType.INTEGER, val, false);
    }

    public static RespValue bulkString(byte[] bytes) {
        if (bytes == null) {
            return NULL_BULK;
        }
        return new RespValue(RespType.BULK_STRING, Arrays.copyOf(bytes, bytes.length), false);
    }

    public static RespValue bulkString(String str) {
        if (str == null) {
            return NULL_BULK;
        }
        return bulkString(str.getBytes(StandardCharsets.UTF_8));
    }

    public static RespValue nullBulkString() {
        return NULL_BULK;
    }

    public static RespValue array(List<RespValue> items) {
        if (items == null) {
            return NULL_ARRAY;
        }
        return new RespValue(RespType.ARRAY, Collections.unmodifiableList(new ArrayList<>(items)), false);
    }

    public static RespValue array(RespValue... items) {
        if (items == null) {
            return NULL_ARRAY;
        }
        return array(Arrays.asList(items));
    }

    public static RespValue nullArray() {
        return NULL_ARRAY;
    }

    public static RespValue emptyArray() {
        return EMPTY_ARRAY;
    }

    public RespType getType() {
        return type;
    }

    public boolean isNull() {
        return isNull;
    }

    public Object getRawValue() {
        return value;
    }

    public String asString() {
        if (isNull) return null;
        if (value instanceof String s) {
            return s;
        }
        if (value instanceof byte[] b) {
            return new String(b, StandardCharsets.UTF_8);
        }
        if (value instanceof Long l) {
            return l.toString();
        }
        return value != null ? value.toString() : null;
    }

    public byte[] asBytes() {
        if (isNull) return null;
        if (value instanceof byte[] b) {
            return Arrays.copyOf(b, b.length);
        }
        if (value instanceof String s) {
            return s.getBytes(StandardCharsets.UTF_8);
        }
        if (value instanceof Long l) {
            return l.toString().getBytes(StandardCharsets.UTF_8);
        }
        return null;
    }

    public ByteArrayWrapper asWrapper() {
        byte[] bytes = asBytes();
        return bytes != null ? ByteArrayWrapper.of(bytes) : null;
    }

    public long asLong() {
        if (value instanceof Long l) {
            return l;
        }
        String s = asString();
        if (s == null) {
            throw new NumberFormatException("Null value cannot be converted to long");
        }
        return RedisNumbers.parseStrictLong(s);
    }

    @SuppressWarnings("unchecked")
    public List<RespValue> asArray() {
        if (isNull || type != RespType.ARRAY) {
            return null;
        }
        return (List<RespValue>) value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        RespValue respValue = (RespValue) o;
        if (isNull != respValue.isNull || type != respValue.type) return false;
        if (value instanceof byte[] b1 && respValue.value instanceof byte[] b2) {
            return Arrays.equals(b1, b2);
        }
        return Objects.equals(value, respValue.value);
    }

    @Override
    public int hashCode() {
        if (value instanceof byte[] b) {
            return Objects.hash(type, Arrays.hashCode(b), isNull);
        }
        return Objects.hash(type, value, isNull);
    }

    @Override
    public String toString() {
        if (isNull) {
            return type == RespType.ARRAY ? "*-1" : "$-1";
        }
        if (type == RespType.BULK_STRING) {
            return "$" + ((byte[]) value).length + ":" + asString();
        }
        return type.getPrefix() + String.valueOf(value);
    }
}
