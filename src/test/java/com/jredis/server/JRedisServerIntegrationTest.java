package com.jredis.server;

import com.jredis.config.ServerConfig;
import com.jredis.persistence.AofManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

public class JRedisServerIntegrationTest {
    private JRedisServer server;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        ServerConfig config = new ServerConfig();
        config.setHost("127.0.0.1");
        config.setPort(0); // Selects available dynamic port

        server = new JRedisServer(config);
        server.start();
        port = server.getActualPort();
        assertTrue(port > 0, "Server should be bound to valid ephemeral port");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop();
        }
    }

    private String sendAndReceive(Socket socket, String request) throws Exception {
        OutputStream out = socket.getOutputStream();
        InputStream in = socket.getInputStream();

        out.write(request.getBytes(StandardCharsets.UTF_8));
        out.flush();

        byte[] buf = new byte[4096];
        int read = in.read(buf);
        if (read == -1) {
            return null;
        }
        return new String(buf, 0, read, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("End-to-End PING and ECHO via real TCP socket")
    void testPingAndEcho() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            // RESP PING
            String resp1 = sendAndReceive(socket, "*1\r\n$4\r\nPING\r\n");
            assertEquals("+PONG\r\n", resp1);

            // Inline PING with message
            String resp2 = sendAndReceive(socket, "PING \"jredis rocks\"\r\n");
            assertEquals("$12\r\njredis rocks\r\n", resp2);

            // ECHO
            String resp3 = sendAndReceive(socket, "*2\r\n$4\r\nECHO\r\n$5\r\nhello\r\n");
            assertEquals("$5\r\nhello\r\n", resp3);
        }
    }

    @Test
    @DisplayName("Pipelined commands over single TCP connection")
    void testCommandPipelining() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(2000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            String pipeline = "*3\r\n$3\r\nSET\r\n$4\r\npipe\r\n$5\r\nworks\r\n" +
                              "*2\r\n$3\r\nGET\r\n$4\r\npipe\r\n" +
                              "*2\r\n$4\r\nINCR\r\n$7\r\ncounter\r\n";

            out.write(pipeline.getBytes(StandardCharsets.UTF_8));
            out.flush();

            StringBuilder response = new StringBuilder();
            byte[] buf = new byte[1024];
            while (!response.toString().contains(":1\r\n")) {
                int read = in.read(buf);
                if (read == -1) break;
                response.append(new String(buf, 0, read, StandardCharsets.UTF_8));
            }

            assertTrue(response.toString().contains("+OK\r\n"));
            assertTrue(response.toString().contains("$5\r\nworks\r\n"));
            assertTrue(response.toString().contains(":1\r\n"));
        }
    }

    @Test
    @DisplayName("QUIT command returns OK and closes connection")
    void testQuitCommand() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            String resp = sendAndReceive(socket, "*1\r\n$4\r\nQUIT\r\n");
            assertEquals("+OK\r\n", resp);

            // Socket should now be closed by server
            InputStream in = socket.getInputStream();
            int nextByte = in.read();
            assertEquals(-1, nextByte);
        }
    }

    @Test
    @DisplayName("Concurrency smoke test with multiple client connections")
    void testConcurrentClients() throws Exception {
        int clientCount = 5;
        ExecutorService executor = Executors.newFixedThreadPool(clientCount);
        List<Callable<Boolean>> tasks = new ArrayList<>();

        for (int i = 0; i < clientCount; i++) {
            final int id = i;
            tasks.add(() -> {
                try (Socket socket = new Socket("127.0.0.1", port)) {
                    OutputStream out = socket.getOutputStream();
                    InputStream in = socket.getInputStream();

                    String key = "thread_key_" + id;
                    String val = "thread_val_" + id;

                    String cmdSet = "*3\r\n$3\r\nSET\r\n$" + key.length() + "\r\n" + key + "\r\n$" + val.length() + "\r\n" + val + "\r\n";
                    out.write(cmdSet.getBytes(StandardCharsets.UTF_8));
                    out.flush();

                    byte[] buf = new byte[1024];
                    int r = in.read(buf);
                    String respSet = new String(buf, 0, r, StandardCharsets.UTF_8);
                    if (!"+OK\r\n".equals(respSet)) return false;

                    String cmdGet = "*2\r\n$3\r\nGET\r\n$" + key.length() + "\r\n" + key + "\r\n";
                    out.write(cmdGet.getBytes(StandardCharsets.UTF_8));
                    out.flush();

                    r = in.read(buf);
                    String respGet = new String(buf, 0, r, StandardCharsets.UTF_8);
                    return respGet.contains(val);
                }
            });
        }

        List<Future<Boolean>> futures = executor.invokeAll(tasks);
        for (Future<Boolean> future : futures) {
            assertTrue(future.get(), "Each client thread must succeed");
        }
        executor.shutdown();
    }

    @Test
    @DisplayName("Protocol error sends -ERR Protocol error and closes connection")
    void testProtocolErrorClosesConnection() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            // Send invalid bulk string length (-5 is negative and not -1)
            out.write("$-5\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            byte[] buf = new byte[1024];
            int r = in.read(buf);
            assertTrue(r > 0, "Server must respond with error message");
            String resp = new String(buf, 0, r, StandardCharsets.UTF_8);
            assertTrue(resp.startsWith("-ERR Protocol error"), "Must reply with -ERR Protocol error");

            // Server must close the connection after protocol error
            int next = in.read();
            assertEquals(-1, next, "Connection must be closed by server on protocol error");
        }
    }

    @Test
    @DisplayName("Cross-protocol HTTP requests are rejected and closed")
    void testCrossProtocolHttpClosed() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            out.write("POST / HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            byte[] buf = new byte[1024];
            int r = in.read(buf);
            assertTrue(r > 0, "Server must respond with error");
            String resp = new String(buf, 0, r, StandardCharsets.UTF_8);
            assertTrue(resp.startsWith("-ERR Protocol error"), "Must reject HTTP POST route");

            int next = in.read();
            assertEquals(-1, next, "Connection must be closed after HTTP cross-protocol attack");
        }
    }

    @Test
    @DisplayName("Modern client handshake commands (HELLO, CLIENT, SELECT)")
    void testHandshakeCommands() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            // HELLO 2
            String helloResp = sendAndReceive(socket, "*2\r\n$5\r\nHELLO\r\n$1\r\n2\r\n");
            assertTrue(helloResp.startsWith("*"), "HELLO 2 returns RESP array");
            assertTrue(helloResp.contains("redis"));

            // CLIENT SETNAME
            String setnameResp = sendAndReceive(socket, "*3\r\n$6\r\nCLIENT\r\n$7\r\nSETNAME\r\n$8\r\ntest-cli\r\n");
            assertEquals("+OK\r\n", setnameResp);

            // SELECT 0
            String selectResp = sendAndReceive(socket, "*2\r\n$6\r\nSELECT\r\n$1\r\n0\r\n");
            assertEquals("+OK\r\n", selectResp);
        }
    }

    @Test
    @DisplayName("Slow-reader backpressure and output queue handling")
    void testSlowReaderBackpressure() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            // Send multiple pipelined commands
            int numCommands = 50;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < numCommands; i++) {
                sb.append("*3\r\n$3\r\nSET\r\n$3\r\nsrk\r\n$4\r\ndata\r\n");
            }
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();

            // Read slowly 10 bytes at a time
            int totalBytesRead = 0;
            byte[] smallBuf = new byte[10];
            int expectedBytes = numCommands * 5; // "+OK\r\n" is 5 bytes * 50 = 250 bytes
            while (totalBytesRead < expectedBytes) {
                int r = in.read(smallBuf);
                if (r == -1) break;
                totalBytesRead += r;
                Thread.sleep(5); // Simulate slow reader
            }

            assertEquals(expectedBytes, totalBytesRead);
        }
    }

    @Test
    @DisplayName("Transactions MULTI, EXEC, DISCARD, nested MULTI, and EXECABORT over TCP")
    void testTransactionsOverTcp() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(3000);

            // EXEC without MULTI
            String execErr = sendAndReceive(socket, "*1\r\n$4\r\nEXEC\r\n");
            assertTrue(execErr.startsWith("-ERR EXEC without MULTI"));

            // DISCARD without MULTI
            String discardErr = sendAndReceive(socket, "*1\r\n$7\r\nDISCARD\r\n");
            assertTrue(discardErr.startsWith("-ERR DISCARD without MULTI"));

            // Normal MULTI -> QUEUED -> EXEC
            assertEquals("+OK\r\n", sendAndReceive(socket, "*1\r\n$5\r\nMULTI\r\n"));
            assertEquals("+QUEUED\r\n", sendAndReceive(socket, "*3\r\n$3\r\nSET\r\n$3\r\ntx1\r\n$2\r\nv1\r\n"));
            assertEquals("+QUEUED\r\n", sendAndReceive(socket, "*2\r\n$4\r\nINCR\r\n$5\r\ntxcnt\r\n"));
            assertEquals("+QUEUED\r\n", sendAndReceive(socket, "*2\r\n$3\r\nGET\r\n$3\r\ntx1\r\n"));

            // Nested MULTI returns error without aborting
            String nested = sendAndReceive(socket, "*1\r\n$5\r\nMULTI\r\n");
            assertTrue(nested.startsWith("-ERR MULTI calls can not be nested"));

            String execResp = sendAndReceive(socket, "*1\r\n$4\r\nEXEC\r\n");
            assertTrue(execResp.startsWith("*3\r\n"));
            assertTrue(execResp.contains("+OK\r\n"));
            assertTrue(execResp.contains(":1\r\n"));
            assertTrue(execResp.contains("$2\r\nv1\r\n"));

            // DISCARD clears queued commands
            assertEquals("+OK\r\n", sendAndReceive(socket, "*1\r\n$5\r\nMULTI\r\n"));
            assertEquals("+QUEUED\r\n", sendAndReceive(socket, "*3\r\n$3\r\nSET\r\n$9\r\ndiscarded\r\n$3\r\nbad\r\n"));
            assertEquals("+OK\r\n", sendAndReceive(socket, "*1\r\n$7\r\nDISCARD\r\n"));
            assertEquals("$-1\r\n", sendAndReceive(socket, "*2\r\n$3\r\nGET\r\n$9\r\ndiscarded\r\n"));

            // Queue-time arity error triggers EXECABORT on EXEC
            assertEquals("+OK\r\n", sendAndReceive(socket, "*1\r\n$5\r\nMULTI\r\n"));
            assertEquals("+QUEUED\r\n", sendAndReceive(socket, "*3\r\n$3\r\nSET\r\n$5\r\nnever\r\n$3\r\nset\r\n"));
            String badArity = sendAndReceive(socket, "*1\r\n$3\r\nGET\r\n");
            assertTrue(badArity.startsWith("-ERR wrong number of arguments"));
            String execAbort = sendAndReceive(socket, "*1\r\n$4\r\nEXEC\r\n");
            assertTrue(execAbort.startsWith("-EXECABORT"));
            assertEquals("$-1\r\n", sendAndReceive(socket, "*2\r\n$3\r\nGET\r\n$5\r\nnever\r\n"));
        }
    }

    @Test
    @DisplayName("AOF persistence survives full server restart via TCP")
    void testAofEndToEndRestart(@TempDir Path tempDir) throws Exception {
        ServerConfig cfg1 = new ServerConfig();
        cfg1.setHost("127.0.0.1");
        cfg1.setPort(0);
        cfg1.setAppendOnly(true);
        cfg1.setDir(tempDir.toString());
        cfg1.setAppendFilename("test.aof");
        cfg1.setAppendFsync(AofManager.FsyncPolicy.ALWAYS);

        JRedisServer s1 = new JRedisServer(cfg1);
        s1.start();
        try (Socket sock = new Socket("127.0.0.1", s1.getActualPort())) {
            assertEquals("+OK\r\n", sendAndReceive(sock, "*5\r\n$3\r\nSET\r\n$7\r\npersist\r\n$5\r\nhello\r\n$2\r\nEX\r\n$3\r\n120\r\n"));
            assertEquals(":1\r\n", sendAndReceive(sock, "*2\r\n$4\r\nINCR\r\n$3\r\nseq\r\n"));
        } finally {
            s1.stop();
        }

        ServerConfig cfg2 = new ServerConfig();
        cfg2.setHost("127.0.0.1");
        cfg2.setPort(0);
        cfg2.setAppendOnly(true);
        cfg2.setDir(tempDir.toString());
        cfg2.setAppendFilename("test.aof");
        cfg2.setAppendFsync(AofManager.FsyncPolicy.EVERYSEC);

        JRedisServer s2 = new JRedisServer(cfg2);
        s2.start();
        try (Socket sock = new Socket("127.0.0.1", s2.getActualPort())) {
            assertEquals("$5\r\nhello\r\n", sendAndReceive(sock, "*2\r\n$3\r\nGET\r\n$7\r\npersist\r\n"));
            assertEquals("$1\r\n1\r\n", sendAndReceive(sock, "*2\r\n$3\r\nGET\r\n$3\r\nseq\r\n"));
        } finally {
            s2.stop();
        }
    }

    @Test
    @DisplayName("CRLF in command name and oversized read buffer (>64KB) preserve RESP framing")
    void testCrlfFramingAndLargeBulkPayload() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            // Unknown command containing CRLF must not corrupt RESP framing
            out.write("*1\r\n$10\r\nBAD\r\nCMD!!\r\n*1\r\n$4\r\nPING\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            StringBuilder sb = new StringBuilder();
            byte[] buf = new byte[1024];
            while (!sb.toString().contains("+PONG\r\n")) {
                int r = in.read(buf);
                if (r == -1) break;
                sb.append(new String(buf, 0, r, StandardCharsets.UTF_8));
            }
            assertTrue(sb.toString().startsWith("-ERR unknown command"));
            assertTrue(sb.toString().endsWith("+PONG\r\n"));

            // Bulk string > 64KB forces readBuffer expansion and subsequent shrink
            String largeVal = "Z".repeat(150_000);
            String setReq = "*3\r\n$3\r\nSET\r\n$6\r\nbigkey\r\n$" + largeVal.length() + "\r\n" + largeVal + "\r\n";
            out.write(setReq.getBytes(StandardCharsets.UTF_8));
            out.flush();
            assertEquals("+OK\r\n", sendAndReceive(socket, ""));

            // Verify stored payload length via GET
            out.write("*2\r\n$3\r\nGET\r\n$6\r\nbigkey\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            String expectedPrefix = "$" + largeVal.length() + "\r\n";
            ByteArrayOutputStream getResp = new ByteArrayOutputStream();
            while (getResp.size() < expectedPrefix.length() + largeVal.length() + 2) {
                int r = in.read(buf);
                if (r == -1) break;
                getResp.write(buf, 0, r);
            }
            String getStr = getResp.toString(StandardCharsets.UTF_8);
            assertTrue(getStr.startsWith(expectedPrefix));
            assertEquals(expectedPrefix.length() + largeVal.length() + 2, getStr.length());
        }
    }

    @Test
    @DisplayName("Read buffer clamps to maxQueryBuf so exact power-of-2 maxBulkLength succeeds")
    void testExactMaxBulkLengthBoundary() throws Exception {
        ServerConfig boundedCfg = new ServerConfig();
        boundedCfg.setHost("127.0.0.1");
        boundedCfg.setPort(0);
        int maxBulk = 2 * 1024 * 1024; // 2 MB -> maxQueryBuf = 3 MB
        boundedCfg.setMaxBulkLength(maxBulk);

        JRedisServer boundedServer = new JRedisServer(boundedCfg);
        boundedServer.start();
        try (Socket socket = new Socket("127.0.0.1", boundedServer.getActualPort())) {
            socket.setSoTimeout(5000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            byte[] payload = new byte[maxBulk];
            java.util.Arrays.fill(payload, (byte) 'A');
            String header = "*3\r\n$3\r\nSET\r\n$3\r\nmax\r\n$" + maxBulk + "\r\n";
            out.write(header.getBytes(StandardCharsets.US_ASCII));
            out.write(payload);
            out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();

            byte[] respBuf = new byte[64];
            int r = in.read(respBuf);
            assertEquals("+OK\r\n", new String(respBuf, 0, r, StandardCharsets.UTF_8));
        } finally {
            boundedServer.stop();
        }
    }

    @Test
    @DisplayName("Deeply nested array DoS closes bad client without crashing event loop")
    void testDeeplyNestedArrayDoSResilience() throws Exception {
        try (Socket attacker = new Socket("127.0.0.1", port)) {
            attacker.setSoTimeout(3000);
            OutputStream out = attacker.getOutputStream();
            InputStream in = attacker.getInputStream();

            StringBuilder deep = new StringBuilder();
            for (int i = 0; i < 8000; i++) {
                deep.append("*1\r\n");
            }
            deep.append("$4\r\nPING\r\n");
            out.write(deep.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            byte[] buf = new byte[256];
            int r = in.read(buf);
            assertTrue(r > 0, "Expected error reply before disconnect");
            String err = new String(buf, 0, r, StandardCharsets.UTF_8);
            assertTrue(err.startsWith("-ERR Protocol error"), "Expected Protocol error, got: " + err);
            assertEquals(-1, in.read(), "Attacker socket should be closed");
        }

        // Healthy client must still receive +PONG from the surviving event loop
        try (Socket healthy = new Socket("127.0.0.1", port)) {
            healthy.setSoTimeout(3000);
            assertEquals("+PONG\r\n", sendAndReceive(healthy, "*1\r\n$4\r\nPING\r\n"));
        }
    }

    @Test
    @DisplayName("Bind failure during startup cleans up AOF resources")
    void testBindFailureCleansUpAof(@TempDir Path tempDir) {
        ServerConfig conflict = new ServerConfig();
        conflict.setHost("127.0.0.1");
        conflict.setPort(port); // Already bound by setUp() server
        conflict.setAppendOnly(true);
        conflict.setDir(tempDir.toString());
        conflict.setAppendFilename("conflict.aof");

        JRedisServer failed = new JRedisServer(conflict);
        assertThrows(java.io.IOException.class, failed::start);
        assertFalse(failed.isRunning());
        assertNull(failed.getAofManager(), "AOF manager must be closed and cleared on bind failure");
        assertNull(failed.getRegistry().getAofManager(), "CommandRegistry AOF reference must be cleared on bind failure");
    }

    @Test
    @DisplayName("Null command name inside MULTI marks transaction dirty and aborts EXEC")
    void testNullCommandNameInMultiTriggersExecAbort() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(3000);
            assertEquals("+OK\r\n", sendAndReceive(socket, "*1\r\n$5\r\nMULTI\r\n"));
            assertEquals("+QUEUED\r\n", sendAndReceive(socket, "*3\r\n$3\r\nSET\r\n$7\r\nnulltxk\r\n$3\r\nbad\r\n"));
            String invalidResp = sendAndReceive(socket, "*1\r\n$-1\r\n");
            assertTrue(invalidResp.startsWith("-ERR invalid command name"));
            String execResp = sendAndReceive(socket, "*1\r\n$4\r\nEXEC\r\n");
            assertTrue(execResp.startsWith("-EXECABORT"), "Expected EXECABORT after null command in MULTI, got: " + execResp);
            assertEquals("$-1\r\n", sendAndReceive(socket, "*2\r\n$3\r\nGET\r\n$7\r\nnulltxk\r\n"));
        }
    }

    @Test
    @DisplayName("Valid pipelined command before malformed frame flushes its reply before Protocol error close")
    void testValidCommandReplyFlushedBeforeProtocolError() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            out.write("*3\r\n$3\r\nSET\r\n$8\r\nbeforePE\r\n$2\r\nok\r\n$-5\r\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            byte[] all = in.readAllBytes();
            String resp = new String(all, StandardCharsets.UTF_8);
            assertTrue(resp.startsWith("+OK\r\n-ERR Protocol error"), "Expected +OK before -ERR Protocol error, got: " + resp);
        }
    }

    @Test
    @DisplayName("Large queued replies drain intact before Protocol error closes connection")
    void testQueuedLargeReplyDrainsBeforeProtocolError() throws Exception {
        String bigVal = "x".repeat(512 * 1024);
        String setCmd = "*3\r\n$3\r\nSET\r\n$6\r\nbigpe1\r\n$" + bigVal.length() + "\r\n" + bigVal + "\r\n";
        String getCmd = "*2\r\n$3\r\nGET\r\n$6\r\nbigpe1\r\n";

        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setReceiveBufferSize(4096);
            socket.setSoTimeout(5000);
            assertEquals("+OK\r\n", sendAndReceive(socket, setCmd));

            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            byte[] batch = (getCmd + getCmd + getCmd + "$-5\r\n").getBytes(StandardCharsets.UTF_8);
            out.write(batch);
            out.flush();

            String expectedSingle = "$" + bigVal.length() + "\r\n" + bigVal + "\r\n";
            String expectedPrefix = expectedSingle + expectedSingle + expectedSingle + "-ERR Protocol error";
            String resp = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(resp.startsWith(expectedPrefix),
                    "Expected 3 intact 512KB replies followed by -ERR Protocol error, len=" + resp.length());
        }
    }
}
