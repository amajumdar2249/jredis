package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import java.util.List;

/**
 * Handlers for key expiration and metadata commands.
 */
public class KeyCommands {

    public static RespValue expire(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'expire' command");
        }
        String key = args.get(1).asString();
        long seconds;
        try {
            seconds = Long.parseLong(args.get(2).asString());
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

        long expireAtMillis = System.currentTimeMillis() + (seconds * 1000);
        obj.setExpireAtMillis(expireAtMillis);
        return RespValue.integer(1);
    }

    public static RespValue pexpire(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 3) {
            return RespValue.error("ERR wrong number of arguments for 'pexpire' command");
        }
        String key = args.get(1).asString();
        long millis;
        try {
            millis = Long.parseLong(args.get(2).asString());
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

        long expireAtMillis = System.currentTimeMillis() + millis;
        obj.setExpireAtMillis(expireAtMillis);
        return RespValue.integer(1);
    }

    public static RespValue ttl(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'ttl' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(-2);
        }
        return RespValue.integer(obj.getTtlSeconds(System.currentTimeMillis()));
    }

    public static RespValue pttl(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'pttl' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(-2);
        }
        return RespValue.integer(obj.getTtlMillis(System.currentTimeMillis()));
    }

    public static RespValue persist(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'persist' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        return RespValue.integer(obj.persist() ? 1 : 0);
    }

    public static RespValue type(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'type' command");
        }
        String key = args.get(1).asString();
        RedisObject obj = db.get(key);
        if (obj == null) {
            return RespValue.simpleString("none");
        }
        return RespValue.simpleString(obj.getType().getTypeName());
    }
}
