package com.jredis.config;

import com.jredis.persistence.AofManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ServerConfigTest {

    @Test
    @DisplayName("Valid CLI flags parse cleanly including boundary values")
    void testValidCliParsing() {
        ServerConfig cfg = ServerConfig.parse(new String[]{
                "-p", "6399",
                "--host", "0.0.0.0",
                "--maxclients", "500",
                "--timeout", "30",
                "--protected-mode", "no",
                "--appendonly", "yes",
                "--appendfilename", "custom.aof",
                "--appendfsync", "always",
                "--dir", "./data",
                "--aof-load-truncated", "false",
                "--slowlog-log-slower-than", "-1",
                "--slowlog-max-len", "0"
        });

        assertEquals(6399, cfg.getPort());
        assertEquals("0.0.0.0", cfg.getHost());
        assertEquals(500, cfg.getMaxClients());
        assertEquals(30L, cfg.getIdleTimeoutSeconds());
        assertFalse(cfg.isProtectedMode());
        assertTrue(cfg.isAppendOnly());
        assertEquals("custom.aof", cfg.getAppendFilename());
        assertEquals(AofManager.FsyncPolicy.ALWAYS, cfg.getAppendFsync());
        assertEquals("./data", cfg.getDir());
        assertFalse(cfg.isAofLoadTruncated());
        assertEquals(-1L, cfg.getSlowlogLogSlowerThan());
        assertEquals(0, cfg.getSlowlogMaxLen());

        ServerConfig ephemeralPort = ServerConfig.parse(new String[]{"--port", "0"});
        assertEquals(0, ephemeralPort.getPort());
    }

    @Test
    @DisplayName("Invalid, out-of-range, or incomplete CLI flags fail strictly with IllegalArgumentException")
    void testInvalidCliFlagsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--port", "abc"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--port", "-1"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--port", "65536"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--port"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--host", " "}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--maxclients", "0"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--timeout", "-1"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--protected-mode", "maybe"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--appendonly", "1"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--appendfsync", "bogus"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--aof-load-truncated", "off"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--slowlog-log-slower-than", "-2"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--slowlog-max-len", "-1"}));
        assertThrows(IllegalArgumentException.class, () -> ServerConfig.parse(new String[]{"--unknown-flag"}));

        assertThrows(IllegalArgumentException.class, () -> AofManager.FsyncPolicy.parse("bogus"));
        assertThrows(IllegalArgumentException.class, () -> AofManager.FsyncPolicy.parse(null));
    }
}
