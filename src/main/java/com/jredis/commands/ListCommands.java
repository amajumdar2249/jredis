package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.ByteArrayWrapper;
import com.jredis.storage.DataType;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import com.jredis.util.RedisNumbers;

import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Handlers for Redis list commands.
 */
public class ListCommands {

    public static RespValue lpush(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'lpush' command");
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
            obj = RedisObject.ofList();
            db.put(key, obj);
        } else if (obj.getType() != DataType.LIST) {
            return RespValue.wrongType();
        }

        Deque<byte[]> list = obj.asList();
        for (int i = 2; i < args.size(); i++) {
            list.addFirst(args.get(i).asBytes());
        }
        return RespValue.integer(list.size());
    }

    public static RespValue rpush(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 3) {
            return RespValue.error("ERR wrong number of arguments for 'rpush' command");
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
            obj = RedisObject.ofList();
            db.put(key, obj);
        } else if (obj.getType() != DataType.LIST) {
            return RespValue.wrongType();
        }

        Deque<byte[]> list = obj.asList();
        for (int i = 2; i < args.size(); i++) {
            list.addLast(args.get(i).asBytes());
        }
        return RespValue.integer(list.size());
    }

    public static RespValue lpop(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2 || args.size() > 3) {
            return RespValue.error("ERR wrong number of arguments for 'lpop' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.nullBulkString();
        }
        if (obj.getType() != DataType.LIST) {
            return RespValue.wrongType();
        }

        Deque<byte[]> list = obj.asList();
        if (list.isEmpty()) {
            db.delete(key);
            return RespValue.nullBulkString();
        }

        if (args.size() == 2) {
            byte[] popped = list.removeFirst();
            if (list.isEmpty()) {
                db.delete(key);
            }
            return RespValue.bulkString(popped);
        } else {
            int count;
            try {
                count = RedisNumbers.parseStrictInt(args.get(2).asString());
                if (count < 0) return RespValue.error("ERR value is out of range, must be positive");
            } catch (NumberFormatException e) {
                return RespValue.error("ERR value is not an integer or out of range");
            }

            List<RespValue> result = new ArrayList<>();
            while (count > 0 && !list.isEmpty()) {
                result.add(RespValue.bulkString(list.removeFirst()));
                count--;
            }
            if (list.isEmpty()) {
                db.delete(key);
            }
            return RespValue.array(result);
        }
    }

    public static RespValue rpop(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2 || args.size() > 3) {
            return RespValue.error("ERR wrong number of arguments for 'rpop' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.nullBulkString();
        }
        if (obj.getType() != DataType.LIST) {
            return RespValue.wrongType();
        }

        Deque<byte[]> list = obj.asList();
        if (list.isEmpty()) {
            db.delete(key);
            return RespValue.nullBulkString();
        }

        if (args.size() == 2) {
            byte[] popped = list.removeLast();
            if (list.isEmpty()) {
                db.delete(key);
            }
            return RespValue.bulkString(popped);
        } else {
            int count;
            try {
                count = RedisNumbers.parseStrictInt(args.get(2).asString());
                if (count < 0) return RespValue.error("ERR value is out of range, must be positive");
            } catch (NumberFormatException e) {
                return RespValue.error("ERR value is not an integer or out of range");
            }

            List<RespValue> result = new ArrayList<>();
            while (count > 0 && !list.isEmpty()) {
                result.add(RespValue.bulkString(list.removeLast()));
                count--;
            }
            if (list.isEmpty()) {
                db.delete(key);
            }
            return RespValue.array(result);
        }
    }

    public static RespValue lrange(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 4) {
            return RespValue.error("ERR wrong number of arguments for 'lrange' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        int start;
        int stop;
        try {
            start = RedisNumbers.parseStrictInt(args.get(2).asString());
            stop = RedisNumbers.parseStrictInt(args.get(3).asString());
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }

        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.emptyArray();
        }
        if (obj.getType() != DataType.LIST) {
            return RespValue.wrongType();
        }

        Deque<byte[]> deque = obj.asList();
        int len = deque.size();
        if (len == 0) {
            return RespValue.emptyArray();
        }

        if (start < 0) start = len + start;
        if (stop < 0) stop = len + stop;

        if (start < 0) start = 0;
        if (start >= len || start > stop) {
            return RespValue.emptyArray();
        }
        if (stop >= len) {
            stop = len - 1;
        }

        List<byte[]> listSnapshot = new ArrayList<>(deque);
        List<RespValue> result = new ArrayList<>(stop - start + 1);
        for (int i = start; i <= stop; i++) {
            result.add(RespValue.bulkString(listSnapshot.get(i)));
        }
        return RespValue.array(result);
    }

    public static RespValue llen(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'llen' command");
        }
        ByteArrayWrapper key = args.get(1).asWrapper();
        RedisObject obj = db.getWithStats(key);
        if (obj == null) {
            return RespValue.integer(0);
        }
        if (obj.getType() != DataType.LIST) {
            return RespValue.wrongType();
        }
        return RespValue.integer(obj.asList().size());
    }
}
