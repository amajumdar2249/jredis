package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.RedisDb;
import java.util.ArrayList;
import java.util.List;

/**
 * Server management and utility commands.
 */
public class ServerCommands {

    public static RespValue ping(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() == 1) {
            return RespValue.pong();
        } else if (args.size() == 2) {
            return RespValue.bulkString(args.get(1).asBytes());
        } else {
            return RespValue.error("ERR wrong number of arguments for 'ping' command");
        }
    }

    public static RespValue echo(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'echo' command");
        }
        return RespValue.bulkString(args.get(1).asBytes());
    }

    public static RespValue quit(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (client != null) {
            client.requestQuit();
        }
        return RespValue.ok();
    }

    public static RespValue command(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() > 1 && "DOCS".equalsIgnoreCase(args.get(1).asString())) {
            return RespValue.emptyArray();
        }
        // Standard response returning empty array or basic command list for redis-cli handshake
        return RespValue.emptyArray();
    }

    public static RespValue info(ClientConnection client, RedisDb db, List<RespValue> args) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Server\r\n");
        sb.append("redis_version:7.2.0-jredis\r\n");
        sb.append("redis_mode:standalone\r\n");
        sb.append("os:Java-21-LTS\r\n");
        sb.append("tcp_port:6379\r\n");
        sb.append("uptime_in_seconds:").append(db.getUptimeSeconds()).append("\r\n");

        sb.append("\r\n# Clients\r\n");
        sb.append("connected_clients:1\r\n");

        sb.append("\r\n# Stats\r\n");
        sb.append("total_commands_processed:").append(db.getTotalCommandsProcessed()).append("\r\n");
        sb.append("expired_keys:").append(db.getTotalKeysExpired()).append("\r\n");

        sb.append("\r\n# Keyspace\r\n");
        sb.append("db0:keys=").append(db.size()).append(",expires=0\r\n");

        return RespValue.bulkString(sb.toString());
    }

    public static RespValue dbsize(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 1) {
            return RespValue.error("ERR wrong number of arguments for 'dbsize' command");
        }
        return RespValue.integer(db.size());
    }

    public static RespValue flushdb(ClientConnection client, RedisDb db, List<RespValue> args) {
        db.flushDb();
        return RespValue.ok();
    }

    public static RespValue config(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() >= 3 && "GET".equalsIgnoreCase(args.get(1).asString())) {
            String param = args.get(2).asString();
            List<RespValue> result = new ArrayList<>();
            if ("*".equals(param)) {
                result.add(RespValue.bulkString("port"));
                result.add(RespValue.bulkString("6379"));
                result.add(RespValue.bulkString("databases"));
                result.add(RespValue.bulkString("16"));
                result.add(RespValue.bulkString("maxclients"));
                result.add(RespValue.bulkString("10000"));
            } else if ("port".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("port"));
                result.add(RespValue.bulkString("6379"));
            } else if ("databases".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("databases"));
                result.add(RespValue.bulkString("16"));
            } else if ("maxclients".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("maxclients"));
                result.add(RespValue.bulkString("10000"));
            } else {
                result.add(RespValue.bulkString(param));
                result.add(RespValue.bulkString(""));
            }
            return RespValue.array(result);
        }
        return RespValue.error("ERR unknown or unsupported subcommand for 'config'");
    }
}
