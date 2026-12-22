package io.mop;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

final class CoreProbe implements AutoCloseable {
    private static final URI TARGET = URI.create("https://www.gstatic.com/generate_204");
    private final Path root;
    private final String executable;
    private final HttpClient client = HttpClient.newBuilder().proxy(ProxySelector.of(null))
            .connectTimeout(Duration.ofMillis(500)).build();
    private final ExecutorService executor = Executors.newFixedThreadPool(3,
            Thread.ofVirtual().name("mop-probe-", 0).factory());

    CoreProbe(Path root, String executable) {
        this.root = root;
        this.executable = executable;
    }

    Future<?> submit(JsonObject node, Consumer<OptionalInt> done) {
        return executor.submit(() -> {
            OptionalInt result = OptionalInt.empty();
            try {
                result = measure(node, TARGET);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (IOException | RuntimeException ignored) {
                // A failed core or unreachable endpoint is shown as a failed test for this node.
            }
            done.accept(result);
        });
    }

    OptionalInt measure(JsonObject node, URI target) throws IOException, InterruptedException {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        String secret = UUID.randomUUID().toString();
        String controller = "127.0.0.1:" + port;
        var config = Map.of("external-controller", controller, "secret", secret,
                "log-level", "silent", "unified-delay", false, "proxies", List.of(node));
        Path folder = Files.createTempDirectory(root, "latency-");
        Process process = null;
        try {
            Path path = Files.writeString(folder.resolve("config.yaml"), new Gson().toJson(config));
            process = new ProcessBuilder(executable, "-d", folder.toString(), "-f", path.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            process.onExit().thenRun(() -> CorePool.cleanup(folder));
            String base = "http://" + controller;
            awaitController(process, base + "/version", secret);
            Files.deleteIfExists(path);
            String url = URLEncoder.encode(target.toString(), StandardCharsets.UTF_8);
            var request = request(base + "/proxies/MOP_OUT/delay?timeout=5000&expected=204&url=" + url,
                    secret, Duration.ofSeconds(7));
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return OptionalInt.empty();
            var delay = JsonParser.parseString(response.body()).getAsJsonObject().get("delay");
            // This mihomo version reports an unexpected HTTP status via per-URL health, even if /delay returns 200.
            if (delay == null || !healthy(base, secret, target)) return OptionalInt.empty();
            return OptionalInt.of(delay.getAsInt());
        } finally {
            if (process == null) CorePool.cleanup(folder);
            else process.destroyForcibly();
        }
    }

    private boolean healthy(String base, String secret, URI target) throws IOException, InterruptedException {
        var request = request(base + "/proxies/MOP_OUT", secret, Duration.ofSeconds(1));
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) return false;
        var extra = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonObject("extra");
        var result = extra == null ? null : extra.getAsJsonObject(target.toString());
        return result != null && result.has("alive") && result.get("alive").getAsBoolean();
    }

    private void awaitController(Process process, String url, String secret) throws IOException, InterruptedException {
        var request = request(url, secret, Duration.ofMillis(350));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (process.isAlive() && System.nanoTime() < deadline) {
            try {
                if (client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200) return;
            } catch (ConnectException | HttpTimeoutException ignored) {}
            Thread.sleep(40);
        }
        throw new IOException("测速核心启动失败");
    }

    private static HttpRequest request(String url, String secret, Duration timeout) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .header("Authorization", "Bearer " + secret).build();
    }

    @Override public void close() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        client.close();
    }
}
