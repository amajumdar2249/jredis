package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.DataType;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Handlers for Redis hash commands.
 */
public class HashCommands {

    public static RespValue hset(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 4 || (args.size() - 2) % 2 != 0) {
            return RespValue.error("ERR wrong number of arguments for 'hset' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            obj = RedisObject.ofHash();
            db.put(key, obj);
        } else if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<String, byte[]> map = obj.asHash();
        int added = 0;
        for (int i = 2; i < args.size(); i += 2) {
            String field = args.get(i).asString();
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
        String key = args.get(1).asString();
        String field = args.get(2).asString();

        RedisObject obj = db.get(key);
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
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<String, byte[]> map = obj.asHash();
        int removed = 0;
        for (int i = 2; i < args.size(); i++) {
            String field = args.get(i).asString();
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
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.emptyArray();
        }
        if (obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<String, byte[]> map = obj.asHash();
        List<RespValue> result = new ArrayList<>(map.size() * 2);
        for (Map.Entry<String, byte[]> entry : map.entrySet()) {
            result.add(RespValue.bulkString(entry.getKey()));
            result.add(RespValue.bulkString(entry.getValue()));
        }
        return RespValue.array(result);
    }

    public static RespValue hexists(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'hexists' command");
        }
        String key = args.get(1).asString();
        String field = args.get(2).asString();

        RedisObject obj = db.get(key);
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
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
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
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj != null && obj.getType() != DataType.HASH) {
            return RespValue.wrongType();
        }

        Map<String, byte[]> map = (obj != null) ? obj.asHash() : null;
        List<RespValue> result = new ArrayList<>(args.size() - 2);

        for (int i = 2; i < args.size(); i++) {
            String field = args.get(i).asString();
            if (map == null || !map.containsKey(field)) {
                result.add(RespValue.nullBulkString());
            } else {
                result.add(RespValue.bulkString(map.get(field)));
            }
        }
        return RespValue.array(result);
    }
}
