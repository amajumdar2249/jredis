package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.ByteArrayWrapper;
import com.jredis.storage.DataType;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import com.jredis.util.GlobMatcher;
import com.jredis.util.RedisNumbers;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Handlers for Redis hash commands.
 * Uses ByteArrayWrapper for binary-safe field names and HashMap<ByteArrayWrapper, byte[]>.
 */
public class HashCommands {

    public static RespValue hset(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 4 || (args.size() - 2) % 2 != 0) {
            return RespValue.error("ERR wrong number of arguments for 'hset' command");
        }
        if (args.get(1).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        for (int i = 2; i < args.size(); i += 2) {
            if (args.get(i).isNull() || args.get(i + 1).isNull()) {
                return RespValue.error("ERR syntax error");
            }
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            obj = RedisObject.ofHash();
            db.put(key, obj);
        } else if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<ByteArrayWrapper, byte[]> map = obj.asHash();
        int added = 0;
        for (int i = 2; i < args.size(); i += 2) {
            ByteArrayWrapper field = args.get(i).asWrapper();
            byte[] value = args.get(i + 1).asBytes();
            if (!map.containsKey(field)) {
                added++;
            }
            map.put(field, value);
        }
        return RespValue.integer(added);
    }

    public static RespValue hget(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'hget' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        ByteArrayWrapper field = args.get(2).asWrapper();

        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.nullBulkString();
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        byte[] val = obj.asHash().get(field);
        if (val == null) {
            return RespValue.nullBulkString();
        }
        return RespValue.bulkString(val);
    }

    public static RespValue hdel(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'hdel' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<ByteArrayWrapper, byte[]> map = obj.asHash();
        int removed = 0;
        for (int i = 2; i < args.size(); i++) {
            ByteArrayWrapper field = args.get(i).asWrapper();
            if (map.remove(field) != null) {
                removed++;
            }
        }
        if (map.isEmpty()) {
            db.delete(key);
        }
        return RespValue.integer(removed);
    }

    public static RespValue hgetall(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'hgetall' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.emptyArray();
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<ByteArrayWrapper, byte[]> map = obj.asHash();
        List<RespValue> result = new ArrayList<>(map.size() * 2);
        for (Map.Entry<ByteArrayWrapper, byte[]> entry : map.entrySet()) {
            result.add(RespValue.bulkString(entry.getKey().getRawData()));
            result.add(RespValue.bulkString(entry.getValue()));
        }
        return RespValue.array(result);
    }

    public static RespValue hexists(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'hexists' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        ByteArrayWrapper field = args.get(2).asWrapper();

        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        return RespValue.integer(obj.asHash().containsKey(field) ? 1 : 0);
    }

    public static RespValue hlen(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'hlen' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        return RespValue.integer(obj.asHash().size());
    }

    public static RespValue hmget(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'hmget' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj != null && obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<ByteArrayWrapper, byte[]> map = (obj != null) ? obj.asHash() : null;
        List<RespValue> result = new ArrayList<>(args.size() - 2);

        for (int i = 2; i < args.size(); i++) {
            ByteArrayWrapper field = args.get(i).asWrapper();
            if (map == null || !map.containsKey(field)) {
                result.add(RespValue.nullBulkString());
            } else {
                result.add(RespValue.bulkString(map.get(field)));
            }
        }
        return RespValue.array(result);
    }

    public static RespValue hscan(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'hscan' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        long cursor;
        try {
            cursor = RedisNumbers.parseStrictLong(args.get(2).asString());
            if (cursor < 0) {
                return RespValue.error("ERR invalid cursor");
            }
        } catch (NumberFormatException e) {
            return RespValue.error("ERR invalid cursor");
        }

        byte[] matchPattern = null;
        long count = 10;
        for (int i = 3; i < args.size(); i++) {
            String opt = args.get(i).asString();
            if (opt == null) {
                return RespValue.error("ERR syntax error");
            }
            switch (opt.toUpperCase(Locale.ROOT)) {
                case "MATCH":
                    if (++i >= args.size() || args.get(i).isNull()) {
                        return RespValue.error("ERR syntax error");
                    }
                    matchPattern = args.get(i).asBytes();
                    break;
                case "COUNT":
                    if (++i >= args.size()) {
                        return RespValue.error("ERR syntax error");
                    }
                    try {
                        count = RedisNumbers.parseStrictLong(args.get(i).asString());
                        if (count <= 0) {
                            return RespValue.error("ERR syntax error");
                        }
                    } catch (NumberFormatException e) {
                        return RespValue.error("ERR value is not an integer or out of range");
                    }
                    break;
                default:
                    return RespValue.error("ERR syntax error");
            }
        }

        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.array(
                    RespValue.bulkString("0".getBytes(StandardCharsets.US_ASCII)),
                    RespValue.emptyArray()
            );
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<ByteArrayWrapper, byte[]> map = obj.asHash();
        int total = map.size();
        if (cursor >= total || total == 0) {
            return RespValue.array(
                    RespValue.bulkString("0".getBytes(StandardCharsets.US_ASCII)),
                    RespValue.emptyArray()
            );
        }

        int start = (int) cursor;
        int limit = (int) Math.min(count, (long) total - start);
        int end = start + limit;
        boolean matchAll = matchPattern == null || (matchPattern.length == 1 && matchPattern[0] == '*');

        List<RespValue> items = new ArrayList<>();
        int idx = 0;
        for (Map.Entry<ByteArrayWrapper, byte[]> entry : map.entrySet()) {
            if (idx >= start && idx < end) {
                ByteArrayWrapper field = entry.getKey();
                if (matchAll || GlobMatcher.matches(matchPattern, field.getRawData())) {
                    items.add(RespValue.bulkString(field.getRawData()));
                    items.add(RespValue.bulkString(entry.getValue()));
                }
            }
            idx++;
            if (idx >= end) {
                break;
            }
        }

        long nextCursor = (end >= total) ? 0L : end;
        return RespValue.array(
                RespValue.bulkString(Long.toString(nextCursor).getBytes(StandardCharsets.US_ASCII)),
                RespValue.array(items)
        );
    }
}
