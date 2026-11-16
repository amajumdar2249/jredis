package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.DataType;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Handlers for Redis string commands.
 */
public class StringCommands {

    public static RespValue set(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'set' command");
        }

        String key = args.get(1).asString();
        byte[] value = args.get(2).asBytes();

        long expireAtMillis = -1;
        boolean nx = false;
        boolean xx = false;

        for (int i = 3; i < args.size(); i++) {
            String opt = args.get(i).asString().toUpperCase();
            switch (opt) {
                case "EX":
                    if (++i >= args.size()) return RespValue.error("ERR syntax error");
                    try {
                        long sec = Long.parseLong(args.get(i).asString());
                        if (sec <= 0) return RespValue.error("ERR invalid expire time in 'set' command");
                        expireAtMillis = System.currentTimeMillis() + (sec * 1000);
                    } catch (NumberFormatException e) {
                        return RespValue.error("ERR value is not an integer or out of range");
                    }
                    break;
                case "PX":
                    if (++i >= args.size()) return RespValue.error("ERR syntax error");
                    try {
                        long ms = Long.parseLong(args.get(i).asString());
                        if (ms <= 0) return RespValue.error("ERR invalid expire time in 'set' command");
                        expireAtMillis = System.currentTimeMillis() + ms;
                    } catch (NumberFormatException e) {
                        return RespValue.error("ERR value is not an integer or out of range");
                    }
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

        boolean exists = db.exists(key);
        if (nx && exists) {
            return RespValue.nullBulkString();
        }
        if (xx && !exists) {
            return RespValue.nullBulkString();
        }

        RedisObject obj = RedisObject.ofString(value);
        if (expireAtMillis > 0) {
            obj.setExpireAtMillis(expireAtMillis);
        }
        db.put(key, obj);
        return RespValue.ok();
    }

    public static RespValue get(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'get' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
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
        int count = 0;
        for (int i = 1; i < args.size(); i++) {
            if (db.delete(args.get(i).asString())) {
                count++;
            }
        }
        return RespValue.integer(count);
    }

    public static RespValue exists(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2) {
            return RespValue.error("ERR wrong number of arguments for 'exists' command");
        }
        int count = 0;
        for (int i = 1; i < args.size(); i++) {
            if (db.exists(args.get(i).asString())) {
                count++;
            }
        }
        return RespValue.integer(count);
    }

    public static RespValue incr(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'incr' command");
        }
        return applyIncr(db, args.get(1).asString(), 1L);
    }

    public static RespValue decr(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'decr' command");
        }
        return applyIncr(db, args.get(1).asString(), -1L);
    }

    public static RespValue incrby(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'incrby' command");
        }
        long delta;
        try {
            delta = Long.parseLong(args.get(2).asString());
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }
        return applyIncr(db, args.get(1).asString(), delta);
    }

    private static RespValue applyIncr(RedisDb db, String key, long delta) {
        RedisObject obj = db.get(key);
        long currentVal = 0;
        long expireAtMillis = -1;

        if (obj != null) {
            if (obj.getType() != DataType.STRING) {
                return RespValue.wrongType();
            }
            try {
                currentVal = Long.parseLong(obj.asString());
            } catch (NumberFormatException e) {
                return RespValue.error("ERR value is not an integer or out of range");
            }
            expireAtMillis = obj.getExpireAtMillis();
        }

        long newVal = currentVal + delta;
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
            String key = args.get(i).asString();
            RedisObject obj = db.get(key);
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
        for (int i = 1; i < args.size(); i += 2) {
            String key = args.get(i).asString();
            byte[] val = args.get(i + 1).asBytes();
            db.put(key, RedisObject.ofString(val));
        }
        return RespValue.ok();
    }
}
