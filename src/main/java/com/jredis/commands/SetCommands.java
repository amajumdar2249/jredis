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
import java.util.Set;

/**
 * Handlers for Redis set commands.
 * Uses ByteArrayWrapper for binary-safe set members and LinkedHashSet<ByteArrayWrapper>.
 */
public class SetCommands {

    public static RespValue sadd(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'sadd' command");
        }
        if (args.get(1).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        for (int i = 2; i < args.size(); i++) {
            if (args.get(i).isNull()) {
                return RespValue.error("ERR syntax error");
            }
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            obj = RedisObject.ofSet();
            db.put(key, obj);
        } else if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        Set<ByteArrayWrapper> set = obj.asSet();
        int added = 0;
        for (int i = 2; i < args.size(); i++) {
            if (set.add(args.get(i).asWrapper())) {
                added++;
            }
        }
        return RespValue.integer(added);
    }

    public static RespValue smembers(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'smembers' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.emptyArray();
        }
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        Set<ByteArrayWrapper> set = obj.asSet();
        List<RespValue> result = new ArrayList<>(set.size());
        for (ByteArrayWrapper member : set) {
            result.add(RespValue.bulkString(member.getRawData()));
        }
        return RespValue.array(result);
    }

    public static RespValue srem(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'srem' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        Set<ByteArrayWrapper> set = obj.asSet();
        int removed = 0;
        for (int i = 2; i < args.size(); i++) {
            if (set.remove(args.get(i).asWrapper())) {
                removed++;
            }
        }
        if (set.isEmpty()) {
            db.delete(key);
        }
        return RespValue.integer(removed);
    }

    public static RespValue sismember(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'sismember' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        ByteArrayWrapper member = args.get(2).asWrapper();

        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        return RespValue.integer(obj.asSet().contains(member) ? 1 : 0);
    }

    public static RespValue scard(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'scard' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        return RespValue.integer(obj.asSet().size());
    }

    public static RespValue sscan(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'sscan' command");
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
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        Set<ByteArrayWrapper> set = obj.asSet();
        int total = set.size();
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
        for (ByteArrayWrapper member : set) {
            if (idx >= start && idx < end) {
                if (matchAll || GlobMatcher.matches(matchPattern, member.getRawData())) {
                    items.add(RespValue.bulkString(member.getRawData()));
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
