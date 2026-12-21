package io.mop;

import com.google.gson.*;
import io.netty.channel.*;
import io.netty.handler.proxy.Socks5ProxyHandler;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

final class CorePool implements AutoCloseable {
    private final Path root;
    private final String executable;
    private final Map<JsonObject, Worker> workers = new HashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("mop-idle").factory());

    CorePool(Path root, String executable) {
        this.root = root;
        this.executable = executable;
    }

    private static final class Worker {
        final Process process;
        final Path folder;
        final InetSocketAddress address;
        final String password;
        int users;
        ScheduledFuture<?> idle;
        Worker(Process process, InetSocketAddress address, String password, Path folder) {
            this.folder = folder;
            this.process = process;
            this.address = address;
            this.password = password;
        }
    }

    private Worker start(JsonObject node) throws Exception {
        InetSocketAddress address;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            address = (InetSocketAddress) socket.getLocalSocketAddress();
        }
        String token = UUID.randomUUID().toString();
        var config = Map.of("socks-port", address.getPort(), "allow-lan", false,
                "authentication", List.of("player:" + token), "mode", "rule",
                "proxies", List.of(node), "rules", List.of("MATCH,MOP_OUT"));
        Path dir = Files.createTempDirectory(root, "worker-");
        Path file = dir.resolve("config.yaml");
        Process process = null;
        try {
            Files.writeString(file, new Gson().toJson(config));
            process = new ProcessBuilder(executable, "-d", dir.toString(), "-f", file.toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            process.onExit().thenRun(() -> cleanup(dir));
            for (int i = 0; i < 100 && process.isAlive(); i++) {
                Thread.sleep(40);
                try (Socket probe = new Socket()) {
                    probe.connect(address, 100);
                    probe.setSoTimeout(500);
                    probe.getOutputStream().write(new byte[]{5, 1, 2});
                    if (probe.getInputStream().read() == 5 && probe.getInputStream().read() == 2) {
                        Files.deleteIfExists(file);
                        return new Worker(process, address, token, dir);
                    }
                } catch (ConnectException ignored) {}
            }
            throw new IOException();
        } catch (Exception e) {
            if (process != null) process.destroyForcibly();
            else cleanup(dir);
            throw e;
        }
    }

    private static void cleanup(Path dir) {
        try (var paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException ignored) {}
    }

    synchronized ChannelHandler wrap(JsonObject node, ChannelHandler original) {
        Worker worker = workers.get(node);
        if (worker == null || !worker.process.isAlive()) {
            try {
                worker = start(node);
                workers.put(node, worker);
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new IllegalStateException("mihomo 启动失败，请检查核心程序及节点配置");
            }
        }
        if (worker.idle != null) worker.idle.cancel(false);
        Worker current = worker;
        current.users++;
        return new ChannelInitializer<Channel>() {
            @Override protected void initChannel(Channel ch) {
                ch.closeFuture().addListener(f -> release(node, current));
                ch.pipeline().addLast("mop-socks", new Socks5ProxyHandler(current.address, "player", current.password));
                ch.pipeline().addLast(original);
            }
        };
    }

    private synchronized void release(JsonObject node, Worker worker) {
        if (--worker.users != 0 || timer.isShutdown()) return;
        worker.idle = timer.schedule(() -> {
            synchronized (this) {
                if (worker.users == 0 && workers.remove(node, worker)) worker.process.destroy();
            }
        }, 20, TimeUnit.SECONDS);
    }

    @Override public synchronized void close() {
        timer.shutdownNow();
        workers.values().forEach(w -> w.process.destroy());
        for (Worker worker : workers.values()) {
            try {
                if (!worker.process.waitFor(1, TimeUnit.SECONDS)) worker.process.destroyForcibly();
                cleanup(worker.folder);
            } catch (InterruptedException e) {
                worker.process.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }
        workers.clear();
    }
}
