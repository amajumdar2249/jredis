package com.jredis.config;

import com.jredis.persistence.AofManager;
import com.jredis.util.RedisNumbers;

import java.util.Locale;

/**
 * Server configuration for jredis instance.
 */
public class ServerConfig {
    private String host = "127.0.0.1";
    private int port = 6379;
    private int maxClients = 10000;
    private boolean protectedMode = true;
    private long idleTimeoutSeconds = 0; // 0 = disabled
    private int clientOutputBufferLimit = 10 * 1024 * 1024; // 10MB
    private int maxBulkLength = 512 * 1024 * 1024; // 512MB
    private int maxMultiBulkCount = 1024 * 1024; // 1,048,576
    private int maxInlineLength = 64 * 1024; // 64KB
    private long activeExpireIntervalMs = 100;
    private int activeExpireKeySample = 20;

    // Persistence (AOF)
    private boolean appendOnly = false;
    private String dir = ".";
    private String appendFilename = "appendonly.aof";
    private AofManager.FsyncPolicy appendFsync = AofManager.FsyncPolicy.EVERYSEC;
    private boolean aofLoadTruncated = true;

    // Observability (SlowLog)
    private long slowlogLogSlowerThan = 10_000; // 10ms in microseconds
    private int slowlogMaxLen = 128;

    public ServerConfig() {}

    public static ServerConfig parse(String[] args) {
        ServerConfig config = new ServerConfig();
        if (args == null) return config;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg == null) {
                throw new IllegalArgumentException("CLI argument cannot be null");
            }
            if ("-p".equalsIgnoreCase(arg) || "--port".equalsIgnoreCase(arg) || "port".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                int port = parseIntOption(arg, val);
                if (port < 0 || port > 65535) {
                    throw new IllegalArgumentException("Port must be between 0 and 65535, got: " + port);
                }
                config.setPort(port);
            } else if ("-h".equalsIgnoreCase(arg) || "--host".equalsIgnoreCase(arg) || "bind".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                if (val.isBlank()) {
                    throw new IllegalArgumentException("Host value for " + arg + " cannot be blank");
                }
                config.setHost(val);
            } else if ("--maxclients".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                int maxClients = parseIntOption(arg, val);
                if (maxClients < 1) {
                    throw new IllegalArgumentException("--maxclients must be >= 1, got: " + maxClients);
                }
                config.setMaxClients(maxClients);
            } else if ("--timeout".equalsIgnoreCase(arg) || "-t".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                long timeout = parseLongOption(arg, val);
                if (timeout < 0) {
                    throw new IllegalArgumentException("Timeout for " + arg + " must be >= 0, got: " + timeout);
                }
                config.setIdleTimeoutSeconds(timeout);
            } else if ("--protected-mode".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                config.setProtectedMode(parseBooleanFlag(arg, val));
            } else if ("--appendonly".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                config.setAppendOnly(parseBooleanFlag(arg, val));
            } else if ("--appendfilename".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                if (val.isBlank()) {
                    throw new IllegalArgumentException("--appendfilename cannot be blank");
                }
                config.setAppendFilename(val);
            } else if ("--appendfsync".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                config.setAppendFsync(AofManager.FsyncPolicy.parse(val));
            } else if ("--dir".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                if (val.isBlank()) {
                    throw new IllegalArgumentException("--dir cannot be blank");
                }
                config.setDir(val);
            } else if ("--aof-load-truncated".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                config.setAofLoadTruncated(parseBooleanFlag(arg, val));
            } else if ("--slowlog-log-slower-than".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                long slowerThan = parseLongOption(arg, val);
                if (slowerThan < -1) {
                    throw new IllegalArgumentException("--slowlog-log-slower-than must be >= -1, got: " + slowerThan);
                }
                config.setSlowlogLogSlowerThan(slowerThan);
            } else if ("--slowlog-max-len".equalsIgnoreCase(arg)) {
                String val = requireValue(args, ++i, arg);
                int maxLen = parseIntOption(arg, val);
                if (maxLen < 0) {
                    throw new IllegalArgumentException("--slowlog-max-len must be >= 0, got: " + maxLen);
                }
                config.setSlowlogMaxLen(maxLen);
            } else {
                throw new IllegalArgumentException("Unknown CLI option: " + arg);
            }
        }
        return config;
    }

    private static String requireValue(String[] args, int valueIdx, String flag) {
        if (valueIdx >= args.length || args[valueIdx] == null) {
            throw new IllegalArgumentException("Missing value for option: " + flag);
        }
        return args[valueIdx];
    }

    private static int parseIntOption(String flag, String value) {
        try {
            return RedisNumbers.parseStrictInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid integer value for " + flag + ": '" + value + "'", e);
        }
    }

    private static long parseLongOption(String flag, String value) {
        try {
            return RedisNumbers.parseStrictLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid integer value for " + flag + ": '" + value + "'", e);
        }
    }

    private static boolean parseBooleanFlag(String flag, String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "yes", "true" -> true;
            case "no", "false" -> false;
            default -> throw new IllegalArgumentException(
                    "Invalid boolean value for " + flag + ": '" + value + "' (expected yes/no or true/false)");
        };
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public int getMaxClients() {
        return maxClients;
    }

    public void setMaxClients(int maxClients) {
        this.maxClients = maxClients;
    }

    public boolean isProtectedMode() {
        return protectedMode;
    }

    public void setProtectedMode(boolean protectedMode) {
        this.protectedMode = protectedMode;
    }

    public long getIdleTimeoutSeconds() {
        return idleTimeoutSeconds;
    }

    public void setIdleTimeoutSeconds(long idleTimeoutSeconds) {
        this.idleTimeoutSeconds = idleTimeoutSeconds;
    }

    public int getClientOutputBufferLimit() {
        return clientOutputBufferLimit;
    }

    public void setClientOutputBufferLimit(int clientOutputBufferLimit) {
        this.clientOutputBufferLimit = clientOutputBufferLimit;
    }

    public int getMaxBulkLength() {
        return maxBulkLength;
    }

    public void setMaxBulkLength(int maxBulkLength) {
        this.maxBulkLength = maxBulkLength;
    }

    public int getMaxMultiBulkCount() {
        return maxMultiBulkCount;
    }

    public void setMaxMultiBulkCount(int maxMultiBulkCount) {
        this.maxMultiBulkCount = maxMultiBulkCount;
    }

    public int getMaxInlineLength() {
        return maxInlineLength;
    }

    public void setMaxInlineLength(int maxInlineLength) {
        this.maxInlineLength = maxInlineLength;
    }

    public long getActiveExpireIntervalMs() {
        return activeExpireIntervalMs;
    }

    public void setActiveExpireIntervalMs(long activeExpireIntervalMs) {
        this.activeExpireIntervalMs = activeExpireIntervalMs;
    }

    public int getActiveExpireKeySample() {
        return activeExpireKeySample;
    }

    public void setActiveExpireKeySample(int activeExpireKeySample) {
        this.activeExpireKeySample = activeExpireKeySample;
    }

    public boolean isAppendOnly() {
        return appendOnly;
    }

    public void setAppendOnly(boolean appendOnly) {
        this.appendOnly = appendOnly;
    }

    public String getDir() {
        return dir;
    }

    public void setDir(String dir) {
        this.dir = dir;
    }

    public String getAppendFilename() {
        return appendFilename;
    }

    public void setAppendFilename(String appendFilename) {
        this.appendFilename = appendFilename;
    }

    public AofManager.FsyncPolicy getAppendFsync() {
        return appendFsync;
    }

    public void setAppendFsync(AofManager.FsyncPolicy appendFsync) {
        this.appendFsync = appendFsync;
    }

    public boolean isAofLoadTruncated() {
        return aofLoadTruncated;
    }

    public void setAofLoadTruncated(boolean aofLoadTruncated) {
        this.aofLoadTruncated = aofLoadTruncated;
    }

    public long getSlowlogLogSlowerThan() {
        return slowlogLogSlowerThan;
    }

    public void setSlowlogLogSlowerThan(long slowlogLogSlowerThan) {
        this.slowlogLogSlowerThan = slowlogLogSlowerThan;
    }

    public int getSlowlogMaxLen() {
        return slowlogMaxLen;
    }

    public void setSlowlogMaxLen(int slowlogMaxLen) {
        this.slowlogMaxLen = slowlogMaxLen;
    }
}
