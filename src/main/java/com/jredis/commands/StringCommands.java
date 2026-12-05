package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.ByteArrayWrapper;
import com.jredis.storage.DataType;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import com.jredis.util.RedisNumbers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Handlers for Redis string commands.
 */
public class StringCommands {

    public static RespValue set(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'set' command");
        }

        if (args.get(1).isNull() || args.get(2).isNull()) {
            return RespValue.error("ERR syntax error");
        }

        ByteArrayWrapper key = args.get(1).asWrapper();
        byte[] value = args.get(2).asBytes();

        long expireAtMillis = -1;
        boolean hasExpiryOption = false;
        boolean keepTtl = false;
        boolean nx = false;
        boolean xx = false;

        for (int i = 3; i < args.size(); i++) {
            String rawOpt = args.get(i).asString();
            if (rawOpt == null) {
                return RespValue.error("ERR syntax error");
            }
            String opt = rawOpt.toUpperCase(Locale.ROOT);
            switch (opt) {
                case "EX":
                    if (hasExpiryOption || keepTtl) return RespValue.error("ERR syntax error");
                    if (++i >= args.size()) return RespValue.error("ERR syntax error");
                    try {
                        long sec = RedisNumbers.parseStrictLong(args.get(i).asString());
                        if (sec <= 0) return RespValue.error("ERR invalid expire time in 'set' command");
                        long millisToAdd = Math.multiplyExact(sec, 1000L);
                        expireAtMillis = Math.addExact(db.getCurrentTime(), millisToAdd);
                        hasExpiryOption = true;
                    } catch (NumberFormatException | ArithmeticException e) {
                        return RespValue.error("ERR invalid expire time in 'set' command");
                    }
                    break;
                case "PX":
                    if (hasExpiryOption || keepTtl) return RespValue.error("ERR syntax error");
                    if (++i >= args.size()) return RespValue.error("ERR syntax error");
                    try {
                        long ms = RedisNumbers.parseStrictLong(args.get(i).asString());
                        if (ms <= 0) return RespValue.error("ERR invalid expire time in 'set' command");
                        expireAtMillis = Math.addExact(db.getCurrentTime(), ms);
                        hasExpiryOption = true;
                    } catch (NumberFormatException | ArithmeticException e) {
                        return RespValue.error("ERR invalid expire time in 'set' command");
                    }
                    break;
                case "EXAT":
                    if (hasExpiryOption || keepTtl) return RespValue.error("ERR syntax error");
                    if (++i >= args.size()) return RespValue.error("ERR syntax error");
                    try {
                        long unixSec = RedisNumbers.parseStrictLong(args.get(i).asString());
                        if (unixSec <= 0) return RespValue.error("ERR invalid expire time in 'set' command");
                        expireAtMillis = Math.multiplyExact(unixSec, 1000L);
                        hasExpiryOption = true;
                    } catch (NumberFormatException | ArithmeticException e) {
                        return RespValue.error("ERR invalid expire time in 'set' command");
                    }
                    break;
                case "PXAT":
                    if (hasExpiryOption || keepTtl) return RespValue.error("ERR syntax error");
                    if (++i >= args.size()) return RespValue.error("ERR syntax error");
                    try {
                        long unixMs = RedisNumbers.parseStrictLong(args.get(i).asString());
                        if (unixMs <= 0) return RespValue.error("ERR invalid expire time in 'set' command");
                        expireAtMillis = unixMs;
                        hasExpiryOption = true;
                    } catch (NumberFormatException | ArithmeticException e) {
                        return RespValue.error("ERR invalid expire time in 'set' command");
                    }
                    break;
                case "KEEPTTL":
                    if (hasExpiryOption) return RespValue.error("ERR syntax error");
                    keepTtl = true;
                    break;
                case "NX":
                    if (xx) return RespValue.error("ERR syntax error");
                    nx = true;
                    break;
                case "XX":
                    if (nx) return RespValue.error("ERR syntax error");
                    xx = true;
                    break;
                default:
                    return RespValue.error("ERR syntax error");
            }
        }

        RedisObject existing = db.get(key);
        boolean exists = existing != null;
        if (nx && exists) {
            return RespValue.nullBulkString();
        }
        if (xx && !exists) {
            return RespValue.nullBulkString();
        }

        if (!db.isReplaying() && hasExpiryOption && expireAtMillis <= db.getCurrentTime()) {
            db.delete(key);
            return RespValue.ok();
        }

        RedisObject obj = RedisObject.ofString(value);
        if (hasExpiryOption) {
            obj.setExpireAtMillis(expireAtMillis);
        } else if (keepTtl && existing != null && existing.hasExpiry()) {
            obj.setExpireAtMillis(existing.getExpireAtMillis());
        }
        db.put(key, obj);
        return RespValue.ok();
    }

    public static RespValue get(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'get' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.nullBulkString();
        }
        if (obj.getType() != DataType.STRING) {
            return RespValue.wrongType();
        }
        return RespValue.bulkString(obj.asStringBytes());
    }

    public static RespValue del(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2) {
            return RespValue.error("ERR wrong number of arguments for 'del' command");
        }
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).isNull()) {
                return RespValue.error("ERR syntax error");
            }
        }
        int count = 0;
        for (int i = 1; i < args.size(); i++) {
            if (db.delete(args.get(i).asWrapper())) {
                count++;
            }
        }
        return RespValue.integer(count);
    }

    public static RespValue exists(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2) {
            return RespValue.error("ERR wrong number of arguments for 'exists' command");
        }
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).isNull()) {
                return RespValue.error("ERR syntax error");
            }
        }
        int count = 0;
        for (int i = 1; i < args.size(); i++) {
            if (db.getWithStats(args.get(i).asWrapper()) != null) {
                count++;
            }
        }
        return RespValue.integer(count);
    }

    public static RespValue incr(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'incr' command");
        }
        if (args.get(1).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        return applyIncr(db, args.get(1).asWrapper(), 1L);
    }

    public static RespValue decr(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'decr' command");
        }
        if (args.get(1).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        return applyIncr(db, args.get(1).asWrapper(), -1L);
    }

    public static RespValue incrby(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'incrby' command");
        }
        if (args.get(1).isNull() || args.get(2).isNull()) {
            return RespValue.error("ERR syntax error");
        }
        long delta;
        try {
            delta = RedisNumbers.parseStrictLong(args.get(2).asString());
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }
        return applyIncr(db, args.get(1).asWrapper(), delta);
    }

    private static RespValue applyIncr(RedisDb db, ByteArrayWrapper key, long delta) {
        RedisObject obj = db.get(key);
        long currentVal = 0;
        long expireAtMillis = -1;

        if (obj != null) {
            if (obj.getType() != DataType.STRING) {
                return RespValue.wrongType();
            }
            try {
                currentVal = RedisNumbers.parseStrictLong(obj.asString());
            } catch (NumberFormatException e) {
                return RespValue.error("ERR value is not an integer or out of range");
            }
            expireAtMillis = obj.getExpireAtMillis();
        }

        long newVal;
        try {
            newVal = Math.addExact(currentVal, delta);
        } catch (ArithmeticException e) {
            return RespValue.error("ERR increment or decrement would overflow");
        }

        RedisObject newObj = RedisObject.ofString(Long.toString(newVal));
        if (expireAtMillis > 0) {
            newObj.setExpireAtMillis(expireAtMillis);
        }
        db.put(key, newObj);
        return RespValue.integer(newVal);
    }

    public static RespValue mget(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2) {
            return RespValue.error("ERR wrong number of arguments for 'mget' command");
        }
        List<RespValue> result = new ArrayList<>(args.size() - 1);
        for (int i = 1; i < args.size(); i++) {
            ByteArrayWrapper key = args.get(i).asWrapper();
            RedisObject obj = db.getWithStats(key);
            if (obj == null || obj.getType() != DataType.STRING) {
                result.add(RespValue.nullBulkString());
            } else {
                result.add(RespValue.bulkString(obj.asStringBytes()));
            }
        }
        return RespValue.array(result);
    }

    public static RespValue mset(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3 || (args.size() - 1) % 2 != 0) {
            return RespValue.error("ERR wrong number of arguments for 'mset' command");
        }
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).isNull()) {
                return RespValue.error("ERR syntax error");
            }
        }
        for (int i = 1; i < args.size(); i += 2) {
            ByteArrayWrapper key = args.get(i).asWrapper();
            byte[] val = args.get(i + 1).asBytes();
            db.put(key, RedisObject.ofString(val));
        }
        return RespValue.ok();
    }
}
