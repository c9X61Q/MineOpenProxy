package io.mop;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class CoreProbeTest {
    @TempDir Path dir;

    @Test @Timeout(20) void realCoreMeasuresThroughNodeAndRejectsWrongStatus() throws Exception {
        String executable = System.getenv("MIHOMO_TEST_BIN");
        Assumptions.assumeTrue(executable != null);
        try (var upstream = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"));
             var probe = new CoreProbe(dir, executable)) {
            upstream.setSoTimeout(8000);
            var fixture = CompletableFuture.runAsync(() -> {
                try {
                    respond(upstream, "204 No Content");
                    respond(upstream, "404 Not Found");
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });

            JsonObject proxy = new JsonObject();
            proxy.addProperty("name", "MOP_OUT");
            proxy.addProperty("type", "http");
            proxy.addProperty("server", "127.0.0.1");
            proxy.addProperty("port", upstream.getLocalPort());
            URI target = URI.create("http://latency.invalid/check");
            assertTrue(probe.measure(proxy, target).orElseThrow() > 0);
            assertTrue(probe.measure(proxy, target).isEmpty());
            fixture.get(10, TimeUnit.SECONDS);
        }
    }

    private static void respond(ServerSocket upstream, String status) throws IOException {
        try (Socket client = upstream.accept()) {
            client.setSoTimeout(5000);
            var in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
            var out = client.getOutputStream();
            assertEquals("CONNECT latency.invalid:80 HTTP/1.1", in.readLine());
            skipHeaders(in);
            out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            assertEquals("HEAD /check HTTP/1.1", in.readLine());
            skipHeaders(in);
            out.write(("HTTP/1.1 " + status + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
        }
    }

    private static void skipHeaders(BufferedReader in) throws IOException {
        for (String line; (line = in.readLine()) != null && !line.isEmpty();) {}
    }
}
