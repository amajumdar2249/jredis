package com.jredis.config;

import com.jredis.persistence.AofManager;
import com.jredis.util.RedisNumbers;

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
            if (("-p".equalsIgnoreCase(arg) || "--port".equalsIgnoreCase(arg) || "port".equalsIgnoreCase(arg)) && i + 1 < args.length) {
                try {
                    config.setPort(RedisNumbers.parseStrictInt(args[++i]));
                } catch (NumberFormatException ignored) {}
            } else if (("-h".equalsIgnoreCase(arg) || "--host".equalsIgnoreCase(arg) || "bind".equalsIgnoreCase(arg)) && i + 1 < args.length) {
                config.setHost(args[++i]);
            } else if ("--maxclients".equalsIgnoreCase(arg) && i + 1 < args.length) {
                try {
                    config.setMaxClients(RedisNumbers.parseStrictInt(args[++i]));
                } catch (NumberFormatException ignored) {}
            } else if (("--timeout".equalsIgnoreCase(arg) || "-t".equalsIgnoreCase(arg)) && i + 1 < args.length) {
                try {
                    config.setIdleTimeoutSeconds(RedisNumbers.parseStrictLong(args[++i]));
                } catch (NumberFormatException ignored) {}
            } else if ("--protected-mode".equalsIgnoreCase(arg) && i + 1 < args.length) {
                String val = args[++i];
                config.setProtectedMode("yes".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val));
            } else if ("--appendonly".equalsIgnoreCase(arg) && i + 1 < args.length) {
                String val = args[++i];
                config.setAppendOnly("yes".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val));
            } else if ("--appendfilename".equalsIgnoreCase(arg) && i + 1 < args.length) {
                config.setAppendFilename(args[++i]);
            } else if ("--appendfsync".equalsIgnoreCase(arg) && i + 1 < args.length) {
                config.setAppendFsync(AofManager.FsyncPolicy.parse(args[++i]));
            } else if ("--dir".equalsIgnoreCase(arg) && i + 1 < args.length) {
                config.setDir(args[++i]);
            } else if ("--aof-load-truncated".equalsIgnoreCase(arg) && i + 1 < args.length) {
                String val = args[++i];
                config.setAofLoadTruncated("yes".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val));
            } else if ("--slowlog-log-slower-than".equalsIgnoreCase(arg) && i + 1 < args.length) {
                try {
                    config.setSlowlogLogSlowerThan(RedisNumbers.parseStrictLong(args[++i]));
                } catch (NumberFormatException ignored) {}
            } else if ("--slowlog-max-len".equalsIgnoreCase(arg) && i + 1 < args.length) {
                try {
                    config.setSlowlogMaxLen(RedisNumbers.parseStrictInt(args[++i]));
                } catch (NumberFormatException ignored) {}
            }
        }
        return config;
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
