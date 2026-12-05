package com.jredis.commands;

import com.jredis.config.ServerConfig;
import com.jredis.observability.SlowLog;
import com.jredis.protocol.RespType;
import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.RedisDb;
import com.jredis.util.RedisNumbers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Server management, utility, observability, and modern client handshake commands.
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
        if (args.size() != 1) {
            return RespValue.error("ERR wrong number of arguments for 'quit' command");
        }
        if (client != null) {
            client.requestQuit();
        }
        return RespValue.ok();
    }

    public static RespValue command(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() > 1 && "DOCS".equalsIgnoreCase(args.get(1).asString())) {
            return RespValue.emptyArray();
        }
        return RespValue.emptyArray();
    }

    public static RespValue hello(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() > 1) {
            String protoVer = args.get(1).asString();
            if ("3".equals(protoVer)) {
                // Signals to clients that RESP3 is not supported, so they gracefully fall back to RESP2
                return RespValue.error("NOPROTO unsupported protocol version");
            }
        }
        List<RespValue> resp = new ArrayList<>();
        resp.add(RespValue.bulkString("server"));
        resp.add(RespValue.bulkString("redis"));
        resp.add(RespValue.bulkString("version"));
        resp.add(RespValue.bulkString("7.2.0-jredis"));
        resp.add(RespValue.bulkString("proto"));
        resp.add(RespValue.integer(2));
        resp.add(RespValue.bulkString("mode"));
        resp.add(RespValue.bulkString("standalone"));
        resp.add(RespValue.bulkString("role"));
        resp.add(RespValue.bulkString("master"));
        resp.add(RespValue.bulkString("modules"));
        resp.add(RespValue.emptyArray());
        return RespValue.array(resp);
    }

    public static RespValue client(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2) {
            return RespValue.error("ERR wrong number of arguments for 'client' command");
        }
        String rawSub = args.get(1).asString();
        if (rawSub == null) {
            return RespValue.error("ERR syntax error");
        }
        String sub = rawSub.toUpperCase(Locale.ROOT);
        switch (sub) {
            case "SETNAME":
                if (args.size() != 3 || args.get(2).isNull()) {
                    return RespValue.error("ERR syntax error");
                }
                if (client != null) {
                    client.setName(args.get(2).asString());
                }
                return RespValue.ok();
            case "GETNAME":
                if (client != null && client.getName() != null) {
                    return RespValue.bulkString(client.getName());
                }
                return RespValue.nullBulkString();
            case "SETINFO":
                return RespValue.ok();
            default:
                return RespValue.ok();
        }
    }

    public static RespValue select(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 2) {
            return RespValue.error("ERR wrong number of arguments for 'select' command");
        }
        try {
            int dbIndex = RedisNumbers.parseStrictInt(args.get(1).asString());
            if (dbIndex < 0 || dbIndex >= 16) {
                return RespValue.error("ERR DB index is out of range");
            }
            return RespValue.ok();
        } catch (NumberFormatException e) {
            return RespValue.error("ERR value is not an integer or out of range");
        }
    }

    public static RespValue info(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() > 2) {
            return RespValue.error("ERR wrong number of arguments for 'info' command");
        }
        int port = (client != null && client.getConfig() != null) ? db.getServerPort() : 6379;
        long opsPerSec = db.getInstantaneousOpsPerSec();

        StringBuilder sb = new StringBuilder();
        sb.append("# Server\r\n");
        sb.append("redis_version:7.2.0-jredis\r\n");
        sb.append("redis_mode:standalone\r\n");
        sb.append("os:Java-").append(Runtime.version().feature()).append("-LTS\r\n");
        sb.append("java_version:").append(System.getProperty("java.version")).append("\r\n");
        sb.append("tcp_port:").append(port).append("\r\n");
        sb.append("uptime_in_seconds:").append(db.getUptimeSeconds()).append("\r\n");

        sb.append("\r\n# Clients\r\n");
        sb.append("connected_clients:").append(db.getConnectedClientsCount()).append("\r\n");

        sb.append("\r\n# Stats\r\n");
        sb.append("total_commands_processed:").append(db.getTotalCommandsProcessed()).append("\r\n");
        sb.append("instantaneous_ops_per_sec:").append(opsPerSec).append("\r\n");
        sb.append("ops_per_sec:").append(opsPerSec).append("\r\n");
        sb.append("expired_keys:").append(db.getTotalKeysExpired()).append("\r\n");
        sb.append("keyspace_hits:").append(db.getKeyspaceHits()).append("\r\n");
        sb.append("keyspace_misses:").append(db.getKeyspaceMisses()).append("\r\n");

        sb.append("\r\n# Keyspace\r\n");
        sb.append("db0:keys=").append(db.size()).append(",expires=").append(db.getExpireIndex().size()).append("\r\n");

        return RespValue.bulkString(sb.toString());
    }

    public static RespValue dbsize(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() != 1) {
            return RespValue.error("ERR wrong number of arguments for 'dbsize' command");
        }
        return RespValue.integer(db.size());
    }

    public static RespValue flushdb(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() > 2) {
            return RespValue.error("ERR wrong number of arguments for 'flushdb' command");
        }
        if (args.size() == 2) {
            String mode = args.get(1).asString();
            if (mode == null || (!"ASYNC".equalsIgnoreCase(mode) && !"SYNC".equalsIgnoreCase(mode))) {
                return RespValue.error("ERR syntax error");
            }
        }
        db.flushDb();
        return RespValue.ok();
    }

    public static RespValue slowlog(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() < 2) {
            return RespValue.error("ERR wrong number of arguments for 'slowlog' command");
        }
        SlowLog slowLog = db.getSlowLog();
        String rawSub = args.get(1).asString();
        if (rawSub == null) {
            return RespValue.error("ERR unknown subcommand or wrong number of arguments for 'slowlog' command");
        }
        String sub = rawSub.toUpperCase(Locale.ROOT);
        switch (sub) {
            case "GET": {
                if (args.size() > 3) {
                    return RespValue.error("ERR wrong number of arguments for 'slowlog|get' command");
                }
                int count = 10;
                if (args.size() == 3) {
                    try {
                        count = RedisNumbers.parseStrictInt(args.get(2).asString());
                        if (count < 0) {
                            count = slowLog.len();
                        }
                    } catch (NumberFormatException e) {
                        return RespValue.error("ERR value is not an integer or out of range");
                    }
                }
                List<SlowLog.Entry> entries = slowLog.get(count);
                List<RespValue> out = new ArrayList<>(entries.size());
                for (SlowLog.Entry entry : entries) {
                    List<RespValue> argVals = new ArrayList<>(entry.args().size());
                    for (String a : entry.args()) {
                        argVals.add(RespValue.bulkString(a));
                    }
                    out.add(RespValue.array(
                            RespValue.integer(entry.id()),
                            RespValue.integer(entry.timestampSeconds()),
                            RespValue.integer(entry.durationMicros()),
                            RespValue.array(argVals),
                            RespValue.bulkString(entry.clientAddress()),
                            RespValue.bulkString(entry.clientName())
                    ));
                }
                return RespValue.array(out);
            }
            case "LEN":
                if (args.size() != 2) {
                    return RespValue.error("ERR wrong number of arguments for 'slowlog|len' command");
                }
                return RespValue.integer(slowLog.len());
            case "RESET":
                if (args.size() != 2) {
                    return RespValue.error("ERR wrong number of arguments for 'slowlog|reset' command");
                }
                slowLog.reset();
                return RespValue.ok();
            default:
                return RespValue.error("ERR unknown subcommand or wrong number of arguments for 'slowlog' command");
        }
    }

    public static RespValue config(ClientConnection client, RedisDb db, List<RespValue> args) {
        if (args.size() >= 2 && "GET".equalsIgnoreCase(args.get(1).asString())) {
            if (args.size() != 3) {
                return RespValue.error("ERR wrong number of arguments for 'config|get' command");
            }
            ServerConfig cfg = client != null ? client.getConfig() : null;
            int maxClients = cfg != null ? cfg.getMaxClients() : 10000;
            String portStr = Integer.toString(db.getServerPort());
            String appendOnly = (cfg != null && cfg.isAppendOnly()) ? "yes" : "no";
            String appendFsync = cfg != null ? cfg.getAppendFsync().name().toLowerCase(Locale.ROOT) : "everysec";
            long slowSlowerThan = cfg != null ? cfg.getSlowlogLogSlowerThan() : db.getSlowLog().getThresholdMicros();
            int slowMaxLen = cfg != null ? cfg.getSlowlogMaxLen() : db.getSlowLog().getMaxLen();

            String param = args.get(2).asString();
            if (param == null) {
                return RespValue.emptyArray();
            }
            List<RespValue> result = new ArrayList<>();
            if ("*".equals(param)) {
                result.add(RespValue.bulkString("port"));
                result.add(RespValue.bulkString(portStr));
                result.add(RespValue.bulkString("databases"));
                result.add(RespValue.bulkString("16"));
                result.add(RespValue.bulkString("maxclients"));
                result.add(RespValue.bulkString(Integer.toString(maxClients)));
                result.add(RespValue.bulkString("appendonly"));
                result.add(RespValue.bulkString(appendOnly));
                result.add(RespValue.bulkString("appendfsync"));
                result.add(RespValue.bulkString(appendFsync));
                result.add(RespValue.bulkString("slowlog-log-slower-than"));
                result.add(RespValue.bulkString(Long.toString(slowSlowerThan)));
                result.add(RespValue.bulkString("slowlog-max-len"));
                result.add(RespValue.bulkString(Integer.toString(slowMaxLen)));
            } else if ("port".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("port"));
                result.add(RespValue.bulkString(portStr));
            } else if ("databases".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("databases"));
                result.add(RespValue.bulkString("16"));
            } else if ("maxclients".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("maxclients"));
                result.add(RespValue.bulkString(Integer.toString(maxClients)));
            } else if ("appendonly".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("appendonly"));
                result.add(RespValue.bulkString(appendOnly));
            } else if ("appendfsync".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("appendfsync"));
                result.add(RespValue.bulkString(appendFsync));
            } else if ("slowlog-log-slower-than".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("slowlog-log-slower-than"));
                result.add(RespValue.bulkString(Long.toString(slowSlowerThan)));
            } else if ("slowlog-max-len".equalsIgnoreCase(param)) {
                result.add(RespValue.bulkString("slowlog-max-len"));
                result.add(RespValue.bulkString(Integer.toString(slowMaxLen)));
            } else {
                result.add(RespValue.bulkString(param));
                result.add(RespValue.bulkString(""));
            }
            return RespValue.array(result);
        }
        return RespValue.error("ERR unknown or unsupported subcommand for 'config'");
    }
}
