package com.jredis.server;

import com.jredis.config.ServerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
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
    @DisplayName("Concurrent client connections execute correctly")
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
}
