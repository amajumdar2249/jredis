package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.ByteArrayWrapper;
import com.jredis.storage.DataType;
import com.jredis.storage.ExpireIndex;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import com.jredis.util.GlobMatcher;
import com.jredis.util.RedisNumbers;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Handlers for key expiration, inspection, pattern search, and cursor pagination commands.
 */
public class KeyCommands {

    public static RespValue expire(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'expire' command");
        }
        if (args.get(1).isNull() || args.get(2).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        long seconds;
        try {
            seconds = RedisNumbers.parseStrictLong(args.get(2).asString());
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }

        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }

        if (seconds <= 0) {
            db.delete(key);
            return RespValue.integer(1);
        }

        long expireAtMillis;
        try {
            long millisToAdd = Math.multiplyExact(seconds, 1000L);
            expireAtMillis = Math.addExact(db.getCurrentTime(), millisToAdd);
        } catch (ArithmeticException e) {
            return RespValue.error("ERR invalid expire time in 'expire' command");
        }

        obj.setExpireAtMillis(expireAtMillis);
        db.getExpireIndex().add(key);
        return RespValue.integer(1);
    }

    public static RespValue pexpire(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'pexpire' command");
        }
        if (args.get(1).isNull() || args.get(2).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        long millis;
        try {
            millis = RedisNumbers.parseStrictLong(args.get(2).asString());
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }

        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }

        if (millis <= 0) {
            db.delete(key);
            return RespValue.integer(1);
        }

        long expireAtMillis;
        try {
            expireAtMillis = Math.addExact(db.getCurrentTime(), millis);
        } catch (ArithmeticException e) {
            return RespValue.error("ERR invalid expire time in 'pexpire' command");
        }

        obj.setExpireAtMillis(expireAtMillis);
        db.getExpireIndex().add(key);
        return RespValue.integer(1);
    }

    public static RespValue expireat(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'expireat' command");
        }
        if (args.get(1).isNull() || args.get(2).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        long unixSeconds;
        try {
            unixSeconds = RedisNumbers.parseStrictLong(args.get(2).asString());
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }

        long expireAtMillis;
        try {
            expireAtMillis = Math.multiplyExact(unixSeconds, 1000L);
        } catch (ArithmeticException e) {
            return RespValue.error("ERR invalid expire time in 'expireat' command");
        }

        return applyAbsoluteExpiry(db, key, expireAtMillis);
    }

    public static RespValue pexpireat(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'pexpireat' command");
        }
        if (args.get(1).isNull() || args.get(2).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        long expireAtMillis;
        try {
            expireAtMillis = RedisNumbers.parseStrictLong(args.get(2).asString());
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }

        return applyAbsoluteExpiry(db, key, expireAtMillis);
    }

    private static RespValue applyAbsoluteExpiry(RedisDb db, ByteArrayWrapper key, long expireAtMillis) {
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }

        if (!db.isReplaying() && expireAtMillis <= db.getCurrentTime()) {
            db.delete(key);
            return RespValue.integer(1);
        }

        obj.setExpireAtMillis(expireAtMillis);
        db.getExpireIndex().add(key);
        return RespValue.integer(1);
    }

    public static RespValue ttl(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'ttl' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(-2);
        }
        return RespValue.integer(obj.getTtlSeconds(db.getCurrentTime()));
    }

    public static RespValue pttl(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'pttl' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(-2);
        }
        return RespValue.integer(obj.getTtlMillis(db.getCurrentTime()));
    }

    public static RespValue persist(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'persist' command");
        }
        if (args.get(1).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        boolean persisted = obj.persist();
        if (persisted) {
            db.getExpireIndex().remove(key);
        }
        return RespValue.integer(persisted ? 1 : 0);
    }

    public static RespValue type(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'type' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.simpleString("none");
        }
        return RespValue.simpleString(obj.getType().getTypeName());
    }

    public static RespValue keys(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'keys' command");
        }
        if (args.get(1).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        byte[] pattern = args.get(1).asBytes();
        boolean matchAll = pattern.length == 1 && pattern[0] == '*';

        ExpireIndex keyIndex = db.getKeyIndex();
        int total = keyIndex.size();
        List<ByteArrayWrapper> snapshot = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            ByteArrayWrapper k = keyIndex.get(i);
            if (k != null) {
                snapshot.add(k);
            }
        }

        List<RespValue> result = new ArrayList<>();
        for (ByteArrayWrapper key : snapshot) {
            if (db.get(key) == null) {
                continue;
            }
            if (matchAll || GlobMatcher.matches(pattern, key.getRawData())) {
                result.add(RespValue.bulkString(key.getRawData()));
            }
        }
        return RespValue.array(result);
    }

    public static RespValue scan(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2) {
            return RespValue.error("ERR wrong number of arguments for 'scan' command");
        }
        long cursor;
        try {
            cursor = RedisNumbers.parseStrictLong(args.get(1).asString());
            if (cursor < 0) {
                return RespValue.error("ERR invalid cursor");
            }
        } catch (NumberFormatException e) {
            return RespValue.error("ERR invalid cursor");
        }

        byte[] matchPattern = null;
        long count = 10;
        String typeFilter = null;

        for (int i = 2; i < args.size(); i++) {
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
                case "TYPE":
                    if (++i >= args.size() || args.get(i).isNull()) {
                        return RespValue.error("ERR syntax error");
                    }
                    typeFilter = args.get(i).asString().toLowerCase(Locale.ROOT);
                    break;
                default:
                    return RespValue.error("ERR syntax error");
            }
        }

        ExpireIndex keyIndex = db.getKeyIndex();
        int total = keyIndex.size();
        if (cursor >= total || total == 0) {
            return RespValue.array(
                    RespValue.bulkString("0".getBytes(StandardCharsets.US_ASCII)),
                    RespValue.emptyArray()
            );
        }

        int start = (int) cursor;
        int limit = (int) Math.min(count, total - start);
        int end = start + limit;

        List<ByteArrayWrapper> batch = new ArrayList<>(limit);
        for (int i = start; i < end; i++) {
            ByteArrayWrapper k = keyIndex.get(i);
            if (k != null) {
                batch.add(k);
            }
        }

        boolean matchAll = matchPattern == null || (matchPattern.length == 1 && matchPattern[0] == '*');
        List<RespValue> matched = new ArrayList<>();
        for (ByteArrayWrapper k : batch) {
            RedisObject obj = db.get(k);
            if (obj == null) {
                continue;
            }
            if (typeFilter != null) {
                DataType dt = obj.getType();
                if (!dt.getTypeName().equals(typeFilter)) {
                    continue;
                }
            }
            if (matchAll || GlobMatcher.matches(matchPattern, k.getRawData())) {
                matched.add(RespValue.bulkString(k.getRawData()));
            }
        }

        long nextCursor = (end >= total) ? 0L : end;
        return RespValue.array(
                RespValue.bulkString(Long.toString(nextCursor).getBytes(StandardCharsets.US_ASCII)),
                RespValue.array(matched)
        );
    }
}
