package com.jredis.config;

/**
 * Server configuration for jredis instance.
 */
public class ServerConfig {
    private String host = "0.0.0.0";
    private int port = 6379;
    private int maxClients = 10000;
    private long activeExpireIntervalMs = 100;
    private int activeExpireKeySample = 20;

    public ServerConfig() {}

    public static ServerConfig parse(String[] args) {
        ServerConfig config = new ServerConfig();
        if (args == null) return config;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (("-p".equalsIgnoreCase(arg) || "--port".equalsIgnoreCase(arg) || "port".equalsIgnoreCase(arg)) && i + 1 < args.length) {
                try {
                    config.setPort(Integer.parseInt(args[++i]));
                } catch (NumberFormatException ignored) {}
            } else if (("-h".equalsIgnoreCase(arg) || "--host".equalsIgnoreCase(arg) || "bind".equalsIgnoreCase(arg)) && i + 1 < args.length) {
                config.setHost(args[++i]);
            } else if ("--maxclients".equalsIgnoreCase(arg) && i + 1 < args.length) {
                try {
                    config.setMaxClients(Integer.parseInt(args[++i]));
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
}
