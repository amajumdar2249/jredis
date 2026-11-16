package com.jredis.commands;

import com.jredis.protocol.RespValue;
import com.jredis.server.ClientConnection;
import com.jredis.storage.RedisDb;
import java.util.List;

/**
 * Functional interface for command execution.
 */
@FunctionalInterface
public interface CommandHandler {
    RespValue handle(ClientConnection client, RedisDb db, List<RespValue> args);
}
