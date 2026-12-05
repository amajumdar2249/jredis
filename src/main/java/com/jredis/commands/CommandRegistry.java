package com.jredis.commands;

import com.jredis.observability.CommandLatencyEvent;
import com.jredis.persistence.AofManager;
import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.ByteArrayWrapper;
import com.jredis.storage.DataType;
import com.jredis.storage.RedisDb;
import com.jredis.storage.RedisObject;
import com.jredis.util.LogSanitizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Command registry, metadata catalog, transaction coordinator, and router
 * mapping incoming RESP commands to their handlers.
 */
public class CommandRegistry {

    public record CommandMeta(
            String name,
            int minArgs,
            int maxArgs,
            String category,
            String syntax,
            String summary,
            boolean writeCommand,
            CommandHandler handler
    ) {
        public boolean hasValidArity(int argCount) {
            return argCount >= minArgs && (maxArgs < 0 || argCount <= maxArgs);
        }
    }

    private final Map<String, CommandMeta> registry = new LinkedHashMap<>();
    private AofManager aofManager;

    public CommandRegistry() {
        registerDefaultCommands();
    }

    public void setAofManager(AofManager aofManager) {
        this.aofManager = aofManager;
    }

    public AofManager getAofManager() {
        return aofManager;
    }

    private void registerDefaultCommands() {
        // Server / Utility & Transactions
        register("PING", 1, 2, "Server", "PING [message]", "Test server connectivity and round-trip latency.", false, ServerCommands::ping);
        register("ECHO", 2, 2, "Server", "ECHO message", "Echo the given message back to the client.", false, ServerCommands::echo);
        register("QUIT", 1, 1, "Server", "QUIT", "Flush pending replies and close the client connection.", false, ServerCommands::quit);
        register("COMMAND", 1, -1, "Server", "COMMAND [DOCS]", "Client handshake command metadata stub.", false, ServerCommands::command);
        register("HELLO", 1, -1, "Server", "HELLO [protover]", "Negotiate RESP2 protocol handshake.", false, ServerCommands::hello);
        register("CLIENT", 2, -1, "Server", "CLIENT SETNAME|GETNAME|SETINFO ...", "Inspect or set client connection metadata.", false, ServerCommands::client);
        register("SELECT", 2, 2, "Server", "SELECT index", "Select logical database index (0-15).", false, ServerCommands::select);
        register("INFO", 1, 2, "Server", "INFO [section]", "Return server, client, stats, and keyspace metrics.", false, ServerCommands::info);
        register("DBSIZE", 1, 1, "Server", "DBSIZE", "Return total number of keys in O(1).", false, ServerCommands::dbsize);
        register("FLUSHDB", 1, 2, "Server", "FLUSHDB", "Remove all keys from the active database.", true, ServerCommands::flushdb);
        register("CONFIG", 2, -1, "Server", "CONFIG GET parameter", "Read runtime configuration parameters.", false, ServerCommands::config);
        register("SLOWLOG", 2, 3, "Server", "SLOWLOG GET [count] | LEN | RESET", "Inspect or reset slow command execution log.", false, ServerCommands::slowlog);
        register("MULTI", 1, 1, "Transactions", "MULTI", "Mark the start of a transaction block.", false, null);
        register("EXEC", 1, 1, "Transactions", "EXEC", "Execute all queued commands atomically in a transaction.", false, null);
        register("DISCARD", 1, 1, "Transactions", "DISCARD", "Discard all queued commands in the active transaction.", false, null);

        // Strings
        register("SET", 3, -1, "String", "SET key value [EX sec | PX ms | EXAT ts | PXAT ts | KEEPTTL] [NX | XX]", "Set a string key with optional TTL and existence flags.", true, StringCommands::set);
        register("GET", 2, 2, "String", "GET key", "Get the string value of a key.", false, StringCommands::get);
        register("DEL", 2, -1, "String", "DEL key [key ...]", "Delete one or more keys.", true, StringCommands::del);
        register("EXISTS", 2, -1, "String", "EXISTS key [key ...]", "Count how many specified keys exist.", false, StringCommands::exists);
        register("INCR", 2, 2, "String", "INCR key", "Increment integer string value by 1.", true, StringCommands::incr);
        register("DECR", 2, 2, "String", "DECR key", "Decrement integer string value by 1.", true, StringCommands::decr);
        register("INCRBY", 3, 3, "String", "INCRBY key increment", "Increment integer string value by signed 64-bit delta.", true, StringCommands::incrby);
        register("MGET", 2, -1, "String", "MGET key [key ...]", "Get values of multiple keys atomically.", false, StringCommands::mget);
        register("MSET", 3, -1, "String", "MSET key value [key value ...]", "Set multiple key-value pairs atomically.", true, StringCommands::mset);

        // Keys & TTL & Scanning
        register("EXPIRE", 3, 3, "Keyspace", "EXPIRE key seconds", "Set relative expiration in seconds.", true, KeyCommands::expire);
        register("PEXPIRE", 3, 3, "Keyspace", "PEXPIRE key milliseconds", "Set relative expiration in milliseconds.", true, KeyCommands::pexpire);
        register("EXPIREAT", 3, 3, "Keyspace", "EXPIREAT key unix-time-seconds", "Set absolute expiration in Unix seconds.", true, KeyCommands::expireat);
        register("PEXPIREAT", 3, 3, "Keyspace", "PEXPIREAT key unix-time-milliseconds", "Set absolute expiration in Unix milliseconds.", true, KeyCommands::pexpireat);
        register("TTL", 2, 2, "Keyspace", "TTL key", "Get remaining time to live in seconds.", false, KeyCommands::ttl);
        register("PTTL", 2, 2, "Keyspace", "PTTL key", "Get remaining time to live in milliseconds.", false, KeyCommands::pttl);
        register("PERSIST", 2, 2, "Keyspace", "PERSIST key", "Remove existing expiration from a key.", true, KeyCommands::persist);
        register("TYPE", 2, 2, "Keyspace", "TYPE key", "Return the data type stored at key.", false, KeyCommands::type);
        register("KEYS", 2, 2, "Keyspace", "KEYS pattern", "Find all keys matching a safe iterative glob pattern.", false, KeyCommands::keys);
        register("SCAN", 2, -1, "Keyspace", "SCAN cursor [MATCH pattern] [COUNT count] [TYPE type]", "Incrementally iterate keys using stateless cursor pagination.", false, KeyCommands::scan);

        // Lists
        register("LPUSH", 3, -1, "List", "LPUSH key element [element ...]", "Prepend one or multiple elements to a list.", true, ListCommands::lpush);
        register("RPUSH", 3, -1, "List", "RPUSH key element [element ...]", "Append one or multiple elements to a list.", true, ListCommands::rpush);
        register("LPOP", 2, 3, "List", "LPOP key [count]", "Remove and return elements from the head of a list.", true, ListCommands::lpop);
        register("RPOP", 2, 3, "List", "RPOP key [count]", "Remove and return elements from the tail of a list.", true, ListCommands::rpop);
        register("LRANGE", 4, 4, "List", "LRANGE key start stop", "Return a slice of elements from a list.", false, ListCommands::lrange);
        register("LLEN", 2, 2, "List", "LLEN key", "Return the length of a list.", false, ListCommands::llen);

        // Hashes
        register("HSET", 4, -1, "Hash", "HSET key field value [field value ...]", "Set field-value pairs in a hash.", true, HashCommands::hset);
        register("HGET", 3, 3, "Hash", "HGET key field", "Get the value of a hash field.", false, HashCommands::hget);
        register("HDEL", 3, -1, "Hash", "HDEL key field [field ...]", "Delete one or more hash fields.", true, HashCommands::hdel);
        register("HGETALL", 2, 2, "Hash", "HGETALL key", "Get all fields and values in a hash.", false, HashCommands::hgetall);
        register("HEXISTS", 3, 3, "Hash", "HEXISTS key field", "Determine whether a hash field exists.", false, HashCommands::hexists);
        register("HLEN", 2, 2, "Hash", "HLEN key", "Return the number of fields in a hash.", false, HashCommands::hlen);
        register("HMGET", 3, -1, "Hash", "HMGET key field [field ...]", "Get values of multiple hash fields.", false, HashCommands::hmget);
        register("HSCAN", 3, -1, "Hash", "HSCAN key cursor [MATCH pattern] [COUNT count]", "Incrementally iterate fields and values of a hash.", false, HashCommands::hscan);

        // Sets
        register("SADD", 3, -1, "Set", "SADD key member [member ...]", "Add one or more members to a set.", true, SetCommands::sadd);
        register("SMEMBERS", 2, 2, "Set", "SMEMBERS key", "Return all members of a set.", false, SetCommands::smembers);
        register("SREM", 3, -1, "Set", "SREM key member [member ...]", "Remove one or more members from a set.", true, SetCommands::srem);
        register("SISMEMBER", 3, 3, "Set", "SISMEMBER key member", "Check whether a member belongs to a set.", false, SetCommands::sismember);
        register("SCARD", 2, 2, "Set", "SCARD key", "Return the cardinality (size) of a set.", false, SetCommands::scard);
        register("SSCAN", 3, -1, "Set", "SSCAN key cursor [MATCH pattern] [COUNT count]", "Incrementally iterate members of a set.", false, SetCommands::sscan);
    }

    public void register(String name, CommandHandler handler) {
        register(name, 1, -1, "Custom", name, "Custom command.", false, handler);
    }

    public void register(String name, int minArgs, int maxArgs, String category, String syntax, String summary, boolean writeCommand, CommandHandler handler) {
        String upper = name.toUpperCase(Locale.ROOT);
        registry.put(upper, new CommandMeta(upper, minArgs, maxArgs, category, syntax, summary, writeCommand, handler));
    }

    public Map<String, CommandMeta> getCommandMetadata() {
        return Collections.unmodifiableMap(registry);
    }

    public RespValue execute(ClientConnection client, RedisDb db, RespValue command) {
        if (command == null || command.asArray() == null || command.asArray().isEmpty()) {
            if (client != null && client.isInMulti()) {
                client.markMultiDirty();
            }
            return RespValue.error("ERR empty command");
        }

        List<RespValue> args = command.asArray();
        String cmdRaw = args.get(0).asString();
        if (cmdRaw == null) {
            if (client != null && client.isInMulti()) {
                client.markMultiDirty();
            }
            return RespValue.error("ERR invalid command name");
        }
        String cmdUpper = cmdRaw.toUpperCase(Locale.ROOT);

        // Handle transaction control commands
        switch (cmdUpper) {
            case "MULTI":
                return handleMulti(client, args);
            case "DISCARD":
                return handleDiscard(client, args);
            case "EXEC":
                return handleExec(client, db, args);
            default:
                break;
        }

        CommandMeta meta = registry.get(cmdUpper);
        if (meta == null || meta.handler() == null) {
            if (client != null && client.isInMulti()) {
                client.markMultiDirty();
            }
            return RespValue.error("ERR unknown command '" + LogSanitizer.sanitize(cmdRaw) + "'");
        }

        // Queue commands if inside a MULTI transaction (except QUIT)
        if (client != null && client.isInMulti() && !"QUIT".equals(cmdUpper)) {
            if (!meta.hasValidArity(args.size())) {
                client.markMultiDirty();
                return RespValue.error("ERR wrong number of arguments for '" + cmdUpper.toLowerCase(Locale.ROOT) + "' command");
            }
            client.queueTransactionCommand(command);
            return RespValue.simpleString("QUEUED");
        }

        return executeSingle(client, db, command, cmdUpper, meta, true);
    }

    /**
     * Replays a command from the AOF file directly against {@code db} without re-appending to AOF.
     */
    public RespValue executeForReplay(RedisDb db, RespValue command) {
        if (command == null || command.asArray() == null || command.asArray().isEmpty()) {
            return RespValue.error("ERR empty command");
        }
        List<RespValue> args = command.asArray();
        String cmdRaw = args.get(0).asString();
        if (cmdRaw == null) {
            return RespValue.error("ERR invalid command name");
        }
        String cmdUpper = cmdRaw.toUpperCase(Locale.ROOT);
        CommandMeta meta = registry.get(cmdUpper);
        if (meta == null || meta.handler() == null) {
            return RespValue.error("ERR unknown command '" + LogSanitizer.sanitize(cmdRaw) + "'");
        }
        return executeSingle(null, db, command, cmdUpper, meta, false);
    }

    private RespValue handleMulti(ClientConnection client, List<RespValue> args) {
        if (args.size() != 1) {
            if (client != null && client.isInMulti()) {
                client.markMultiDirty();
            }
            return RespValue.error("ERR wrong number of arguments for 'multi' command");
        }
        if (client == null) {
            return RespValue.error("ERR MULTI requires a client connection");
        }
        if (client.isInMulti()) {
            return RespValue.error("ERR MULTI calls can not be nested");
        }
        client.enterMulti();
        return RespValue.ok();
    }

    private RespValue handleDiscard(ClientConnection client, List<RespValue> args) {
        if (args.size() != 1) {
            if (client != null && client.isInMulti()) {
                client.markMultiDirty();
            }
            return RespValue.error("ERR wrong number of arguments for 'discard' command");
        }
        if (client == null || !client.isInMulti()) {
            return RespValue.error("ERR DISCARD without MULTI");
        }
        client.discardMulti();
        return RespValue.ok();
    }

    private RespValue handleExec(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 1) {
            if (client != null && client.isInMulti()) {
                client.markMultiDirty();
            }
            return RespValue.error("ERR wrong number of arguments for 'exec' command");
        }
        if (client == null || !client.isInMulti()) {
            return RespValue.error("ERR EXEC without MULTI");
        }
        if (client.isMultiDirty()) {
            client.discardMulti();
            return RespValue.error("EXECABORT Transaction discarded because of previous errors.");
        }

        List<RespValue> queued = client.drainTransactionQueue();
        client.discardMulti();

        List<RespValue> results = new ArrayList<>(queued.size());
        List<RespValue> aofBatch = new ArrayList<>();

        db.refreshTime();
        try {
            for (RespValue qCmd : queued) {
                List<RespValue> qArgs = qCmd.asArray();
                String qName = qArgs.get(0).asString().toUpperCase(Locale.ROOT);
                CommandMeta meta = registry.get(qName);
                if (meta == null || meta.handler() == null) {
                    results.add(RespValue.error("ERR unknown command '" + qArgs.get(0).asString() + "'"));
                    continue;
                }
                RespValue res = executeSingleNoTimeRefresh(client, db, qCmd, qName, meta, false);
                results.add(res);
                if (aofManager != null && !aofManager.isReplaying() && meta.writeCommand() && res != null && res.getType() != RespType.ERROR) {
                    collectAofMutations(db, qName, qCmd, res, aofBatch);
                }
            }
        } finally {
            db.clearCachedTime();
        }

        if (aofManager != null && !aofManager.isReplaying() && !aofBatch.isEmpty()) {
            List<RespValue> framedBatch = new ArrayList<>(aofBatch.size() + 2);
            framedBatch.add(RespValue.array(RespValue.bulkString("MULTI")));
            framedBatch.addAll(aofBatch);
            framedBatch.add(RespValue.array(RespValue.bulkString("EXEC")));
            try {
                aofManager.appendCommands(framedBatch);
            } catch (RuntimeException aofErr) {
                return RespValue.error("ERR AOF persistence failed: " + LogSanitizer.sanitize(aofErr.getMessage()));
            }
        }

        return RespValue.array(results);
    }

    private RespValue executeSingle(ClientConnection client, RedisDb db, RespValue command, String cmdUpper, CommandMeta meta, boolean recordAof) {
        db.refreshTime();
        try {
            return executeSingleNoTimeRefresh(client, db, command, cmdUpper, meta, recordAof);
        } finally {
            db.clearCachedTime();
        }
    }

    private RespValue executeSingleNoTimeRefresh(ClientConnection client, RedisDb db, RespValue command, String cmdUpper, CommandMeta meta, boolean recordAof) {
        List<RespValue> args = command.asArray();
        db.incrementCommandsProcessed();

        CommandLatencyEvent jfrEvent = new CommandLatencyEvent();
        boolean jfrEnabled = jfrEvent.isEnabled();
        if (jfrEnabled) {
            jfrEvent.begin();
        }

        long startNanos = System.nanoTime();
        RespValue response;
        boolean success = false;
        try {
            response = meta.handler().handle(client, db, args);
            success = response != null && response.getType() != RespType.ERROR;
        } catch (Throwable t) {
            response = RespValue.error("ERR command execution error: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
        }

        long durationMicros = (System.nanoTime() - startNanos) / 1_000L;
        if (jfrEnabled) {
            jfrEvent.command = cmdUpper;
            jfrEvent.durationMicros = durationMicros;
            jfrEvent.success = success;
            jfrEvent.commit();
        }

        recordSlowLog(db, client, cmdUpper, durationMicros, args);

        if (recordAof && aofManager != null && !aofManager.isReplaying() && meta.writeCommand() && response != null && response.getType() != RespType.ERROR) {
            List<RespValue> mutations = new ArrayList<>(2);
            collectAofMutations(db, cmdUpper, command, response, mutations);
            if (!mutations.isEmpty()) {
                try {
                    aofManager.appendCommands(mutations);
                } catch (RuntimeException aofErr) {
                    return RespValue.error("ERR AOF persistence failed: " + LogSanitizer.sanitize(aofErr.getMessage()));
                }
            }
        }

        return response;
    }

    private static void recordSlowLog(RedisDb db, ClientConnection client, String cmdUpper, long durationMicros, List<RespValue> args) {
        if ("SLOWLOG".equals(cmdUpper)) {
            return;
        }
        if (db.getSlowLog().getThresholdMicros() < 0 || durationMicros < db.getSlowLog().getThresholdMicros()) {
            return;
        }
        List<String> strArgs = new ArrayList<>(args.size());
        boolean redactHelloAuth = "HELLO".equals(cmdUpper);
        boolean redactRemaining = false;
        for (int i = 0; i < args.size(); i++) {
            String raw = args.get(i).asString();
            if (redactHelloAuth) {
                if (redactRemaining) {
                    strArgs.add("***");
                    continue;
                }
                if (i >= 2 && "AUTH".equalsIgnoreCase(raw)) {
                    strArgs.add("AUTH");
                    redactRemaining = true;
                    continue;
                }
            }
            strArgs.add(raw);
        }
        String addr = client != null ? client.getRemoteAddressString() : "";
        String name = client != null ? client.getName() : "";
        db.getSlowLog().recordIfSlow(durationMicros, strArgs, addr, name);
    }

    /**
     * Rewrites mutating commands for deterministic AOF replay, converting relative
     * expirations ({@code EXPIRE}, {@code PEXPIRE}, {@code SET ... EX/PX}) into
     * absolute {@code PEXPIREAT} timestamps.
     */
    private static void collectAofMutations(RedisDb db, String cmdUpper, RespValue originalCommand, RespValue response, List<RespValue> out) {
        List<RespValue> args = originalCommand.asArray();
        switch (cmdUpper) {
            case "SET": {
                if (response.isNull()) {
                    return; // NX/XX condition prevented write
                }
                ByteArrayWrapper key = args.get(1).asWrapper();
                RedisObject obj = db.get(key);
                if (obj == null) {
                    // Past EXAT/PXAT deleted key
                    out.add(RespValue.array(RespValue.bulkString("DEL"), args.get(1)));
                } else {
                    appendSetWithOptionalExpiry(out, args.get(1), args.get(2), obj);
                }
                break;
            }
            case "INCR":
            case "DECR":
            case "INCRBY": {
                ByteArrayWrapper key = args.get(1).asWrapper();
                RedisObject obj = db.get(key);
                if (obj == null) {
                    out.add(RespValue.array(RespValue.bulkString("DEL"), args.get(1)));
                } else if (obj.getType() == DataType.STRING) {
                    appendSetWithOptionalExpiry(out, args.get(1), RespValue.bulkString(obj.asStringBytes()), obj);
                }
                break;
            }
            case "EXPIRE":
            case "PEXPIRE":
            case "EXPIREAT":
            case "PEXPIREAT": {
                if (response.getType() == RespType.INTEGER && response.asLong() == 1L) {
                    ByteArrayWrapper key = args.get(1).asWrapper();
                    RedisObject obj = db.get(key);
                    if (obj == null) {
                        out.add(RespValue.array(RespValue.bulkString("DEL"), args.get(1)));
                    } else if (obj.hasExpiry()) {
                        out.add(RespValue.array(
                                RespValue.bulkString("PEXPIREAT"),
                                args.get(1),
                                RespValue.bulkString(Long.toString(obj.getExpireAtMillis()))
                        ));
                    }
                }
                break;
            }
            case "DEL":
            case "PERSIST":
            case "HDEL":
            case "SREM": {
                if (response.getType() == RespType.INTEGER && response.asLong() > 0L) {
                    out.add(originalCommand);
                }
                break;
            }
            case "LPOP":
            case "RPOP": {
                if (!response.isNull() && (response.getType() != RespType.ARRAY || !response.asArray().isEmpty())) {
                    out.add(originalCommand);
                }
                break;
            }
            default:
                out.add(originalCommand);
                break;
        }
    }

    private static void appendSetWithOptionalExpiry(List<RespValue> out, RespValue keyArg, RespValue valueArg, RedisObject obj) {
        if (obj.hasExpiry()) {
            out.add(RespValue.array(
                    RespValue.bulkString("SET"),
                    keyArg,
                    valueArg,
                    RespValue.bulkString("PXAT"),
                    RespValue.bulkString(Long.toString(obj.getExpireAtMillis()))
            ));
        } else {
            out.add(RespValue.array(RespValue.bulkString("SET"), keyArg, valueArg));
        }
    }
}
