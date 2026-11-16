package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.RedisDb;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Command registry and router for mapping incoming RESP commands to their handlers.
 */
public class CommandRegistry {
    private final Map<String, CommandHandler> handlers = new HashMap<>();

    public CommandRegistry() {
        registerDefaultCommands();
    }

    private void registerDefaultCommands() {
        // Server / Utility
        register("PING", ServerCommands::ping);
        register("ECHO", ServerCommands::echo);
        register("QUIT", ServerCommands::quit);
        register("COMMAND", ServerCommands::command);
        register("INFO", ServerCommands::info);
        register("DBSIZE", ServerCommands::dbsize);
        register("FLUSHDB", ServerCommands::flushdb);
        register("CONFIG", ServerCommands::config);

        // Strings
        register("SET", StringCommands::set);
        register("GET", StringCommands::get);
        register("DEL", StringCommands::del);
        register("EXISTS", StringCommands::exists);
        register("INCR", StringCommands::incr);
        register("DECR", StringCommands::decr);
        register("INCRBY", StringCommands::incrby);
        register("MGET", StringCommands::mget);
        register("MSET", StringCommands::mset);

        // Keys & TTL
        register("EXPIRE", KeyCommands::expire);
        register("PEXPIRE", KeyCommands::pexpire);
        register("TTL", KeyCommands::ttl);
        register("PTTL", KeyCommands::pttl);
        register("PERSIST", KeyCommands::persist);
        register("TYPE", KeyCommands::type);

        // Lists
        register("LPUSH", ListCommands::lpush);
        register("RPUSH", ListCommands::rpush);
        register("LPOP", ListCommands::lpop);
        register("RPOP", ListCommands::rpop);
        register("LRANGE", ListCommands::lrange);
        register("LLEN", ListCommands::llen);

        // Hashes
        register("HSET", HashCommands::hset);
        register("HGET", HashCommands::hget);
        register("HDEL", HashCommands::hdel);
        register("HGETALL", HashCommands::hgetall);
        register("HEXISTS", HashCommands::hexists);
        register("HLEN", HashCommands::hlen);
        register("HMGET", HashCommands::hmget);

        // Sets
        register("SADD", SetCommands::sadd);
        register("SMEMBERS", SetCommands::smembers);
        register("SREM", SetCommands::srem);
        register("SISMEMBER", SetCommands::sismember);
        register("SCARD", SetCommands::scard);
    }

    public void register(String name, CommandHandler handler) {
        handlers.put(name.toUpperCase(), handler);
    }

    public RespValue execute(ClientConnection client, RedisDb db, RespValue command) {
        if (command == null || command.asArray() == null || command.asArray().isEmpty()) {
            return RespValue.error("ERR empty command");
        }

        List<RespValue> args = command.asArray();
        String cmdName = args.get(0).asString();
        if (cmdName == null) {
            return RespValue.error("ERR invalid command name");
        }

        CommandHandler handler = handlers.get(cmdName.toUpperCase());
        if (handler == null) {
            return RespValue.error("ERR unknown command '" + cmdName + "'");
        }

        db.incrementCommandsProcessed();
        try {
            return handler.handle(client, db, args);
        } catch (Exception e) {
            return RespValue.error("ERR command execution error: " + e.getMessage());
        }
    }
}
