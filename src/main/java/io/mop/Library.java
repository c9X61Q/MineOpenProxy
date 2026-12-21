package io.mop;

import com.google.gson.*;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.schema.JsonSchema;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.StandardCopyOption.*;

final class Library {
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final Gson JSON = new Gson();
    private final Path file;
    private record State(Map<String, JsonObject> nodes, Map<String, String> routes) {}
    private volatile State state;

    Library(Path dir) throws IOException {
        Files.createDirectories(dir);
        file = dir.resolve("library.json");
        state = Files.notExists(file) ? new State(Map.of(), Map.of())
                : JSON.fromJson(Files.readString(file), State.class);
        if (state == null || state.nodes == null || state.routes == null ||
                !state.nodes.keySet().containsAll(state.routes.values()))
            throw new IOException("代理配置损坏");
    }

    String selected(String key) { return state.routes.get(key); }
    List<String> names() { return List.copyOf(state.nodes.keySet()); }
    JsonObject lookup(String key) {
        State s = state;
        String name = s.routes.get(key);
        return name == null ? null : Objects.requireNonNull(s.nodes.get(name));
    }

    synchronized void bind(String key, String name) throws IOException {
        var routes = new TreeMap<>(state.routes);
        if (name == null) routes.remove(key);
        else {
            if (!state.nodes.containsKey(name)) throw new IOException("节点不存在");
            routes.put(key, name);
        }
        save(new State(state.nodes, routes));
    }

    private void save(State next) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), "library-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(next));
            try { Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, REPLACE_EXISTING); }
            state = next;
        } finally { Files.deleteIfExists(temp); }
    }

    int load(String source) throws IOException {
        if (!source.startsWith("https://") && !source.startsWith("http://")) {
            try (var in = Files.newInputStream(Path.of(source))) { return read(in); }
        }
        URI uri = URI.create(source);
        for (int i = 0; i < 5; i++) {
            if (!Set.of("https", "http").contains(uri.getScheme())) throw new IOException();
            var http = (HttpURLConnection) uri.toURL().openConnection();
            http.setConnectTimeout(8000);
            http.setReadTimeout(15000);
            http.setInstanceFollowRedirects(false);
            http.setRequestProperty("User-Agent", "mihomo/MineOpenProxy");
            try {
                int code = http.getResponseCode();
                if (code == 200) try (var in = http.getInputStream()) { return read(in); }
                if (code < 300 || code >= 400) throw new IOException();
                URI next = uri.resolve(http.getHeaderField("Location"));
                if ("https".equals(uri.getScheme()) && !"https".equals(next.getScheme())) throw new IOException();
                uri = next;
            } finally { http.disconnect(); }
        }
        throw new IOException();
    }

    int read(InputStream in) throws IOException {
        byte[] bytes = in.readNBytes(LIMIT + 1);
        if (bytes.length > LIMIT) throw new IOException();
        var settings = LoadSettings.builder().setSchema(new JsonSchema()).setCodePointLimit(LIMIT)
                .setMaxAliasesForCollections(0).setAllowDuplicateKeys(false).build();
        Object root = new Load(settings).loadFromInputStream(new ByteArrayInputStream(bytes));
        if (!(root instanceof Map<?, ?> doc) || !(doc.get("proxies") instanceof List<?> list))
            throw new IllegalArgumentException();
        var parsed = new TreeMap<String, JsonObject>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m) || !(m.get("name") instanceof String name)
                    || name.isBlank() || !(m.get("type") instanceof String type)
                    || !(m.get("server") instanceof String host) || host.isBlank()
                    || !m.containsKey("port") || m.containsKey("dialer-proxy")
                    || Set.of("direct","reject","pass","dns").contains(type.toLowerCase(Locale.ROOT))
                    || name.chars().anyMatch(Character::isISOControl)) continue;
            JsonObject node = JSON.toJsonTree(m).getAsJsonObject();
            // An imported label must never become part of a rule expression.
            node.addProperty("name", "MOP_OUT");
            if (parsed.put(name, node) != null) throw new IllegalArgumentException();
        }
        if (parsed.isEmpty()) throw new IllegalArgumentException();
        synchronized (this) {
            var nodes = new TreeMap<>(state.nodes);
            nodes.putAll(parsed);
            save(new State(nodes, state.routes));
        }
        return parsed.size();
    }
}
