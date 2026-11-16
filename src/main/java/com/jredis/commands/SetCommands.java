package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.DataType;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Handlers for Redis set commands.
 */
public class SetCommands {

    public static RespValue sadd(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'sadd' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            obj = RedisObject.ofSet();
            db.put(key, obj);
        } else if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        Set<String> set = obj.asSet();
        int added = 0;
        for (int i = 2; i < args.size(); i++) {
            if (set.add(args.get(i).asString())) {
                added++;
            }
        }
        return RespValue.integer(added);
    }

    public static RespValue smembers(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'smembers' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.emptyArray();
        }
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        Set<String> set = obj.asSet();
        List<RespValue> result = new ArrayList<>(set.size());
        for (String member : set) {
            result.add(RespValue.bulkString(member));
        }
        return RespValue.array(result);
    }

    public static RespValue srem(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'srem' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        Set<String> set = obj.asSet();
        int removed = 0;
        for (int i = 2; i < args.size(); i++) {
            if (set.remove(args.get(i).asString())) {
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
        String key = args.get(1).asString();
        String member = args.get(2).asString();

        RedisObject obj = db.get(key);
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
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.SET) {
            return RespValue.wrongType();
        }

        return RespValue.integer(obj.asSet().size());
    }
}
