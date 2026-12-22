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
    private static final String LEGACY = "legacy";
    private final Path file;
    private volatile State state;
    private volatile long revision;

    enum Kind {
        FILE("文件"), SUBSCRIPTION("订阅"), LEGACY("旧版导入");
        final String label;
        Kind(String label) { this.label = label; }
    }

    record NodeId(String source, String name) {}
    record NodeInfo(NodeId id, String sourceLabel) {}
    record SourceInfo(String id, Kind kind, String label, String alias, String detail, int count) {}
    record Imported(String id, int count) {}
    record Route(NodeId id, JsonObject node) {}

    static final class SourceConflict extends IOException {
        SourceConflict(String message) { super(message); }
    }

    private record Location(Kind kind, String value) {
        static Location parse(String input) {
            String value = input.strip();
            if (value.isEmpty()) throw new IllegalArgumentException();
            if (value.regionMatches(true, 0, "http://", 0, 7)
                    || value.regionMatches(true, 0, "https://", 0, 8)) {
                URI uri = URI.create(value);
                if (uri.getHost() == null || uri.getUserInfo() != null) throw new IllegalArgumentException();
                // URL fragments are never sent to the subscription server.
                value = value.split("#", 2)[0];
                return new Location(Kind.SUBSCRIPTION, value);
            }
            return new Location(Kind.FILE, Path.of(value).toAbsolutePath().normalize().toString());
        }

        String detail() {
            return switch (kind) {
                case LEGACY -> "从旧版配置迁移";
                case FILE -> value;
                case SUBSCRIPTION -> URI.create(value).getHost();
            };
        }

        String label() {
            return kind == Kind.FILE ? Path.of(value).getFileName().toString()
                    : kind == Kind.LEGACY ? kind.label : detail();
        }
    }

    private record Source(Location location, String alias, Map<String, JsonObject> nodes) {
        String label() { return alias.isBlank() ? location.label() : alias; }
        SourceInfo info(String id) {
            return new SourceInfo(id, location.kind, label(), alias, location.detail(), nodes.size());
        }
    }

    private record State(Map<String, Source> sources, Map<String, NodeId> routes) {}
    private record LegacyState(Map<String, JsonObject> nodes, Map<String, String> routes) {}

    Library(Path dir) throws IOException {
        Files.createDirectories(dir);
        file = dir.resolve("library.json");
        if (Files.notExists(file)) {
            state = new State(Map.of(), Map.of());
            return;
        }
        try (var reader = Files.newBufferedReader(file)) {
            JsonObject saved = JsonParser.parseReader(reader).getAsJsonObject();
            if (saved.has("nodes") && !saved.has("sources")) {
                LegacyState old = JSON.fromJson(saved, LegacyState.class);
                if (!old.nodes.keySet().containsAll(old.routes.values())) throw new IOException("代理配置损坏");
                var routes = new TreeMap<String, NodeId>();
                old.routes.forEach((key, name) -> routes.put(key, new NodeId(LEGACY, name)));
                var sources = old.nodes.isEmpty() ? Map.<String, Source>of()
                        : Map.of(LEGACY, new Source(new Location(Kind.LEGACY, ""), "", old.nodes));
                save(new State(sources, routes));
            } else {
                state = JSON.fromJson(saved, State.class);
                Objects.requireNonNull(state.sources);
                Objects.requireNonNull(state.routes);
            }
        } catch (RuntimeException ex) {
            throw new IOException("代理配置损坏", ex);
        }
    }

    long revision() { return revision; }

    List<SourceInfo> sources() {
        return state.sources.entrySet().stream().map(e -> e.getValue().info(e.getKey()))
                .sorted(Comparator.comparing(SourceInfo::label).thenComparing(SourceInfo::id)).toList();
    }

    List<NodeInfo> nodes() {
        return state.sources.entrySet().stream().flatMap(e -> e.getValue().nodes.keySet().stream()
                        .map(name -> new NodeInfo(new NodeId(e.getKey(), name), e.getValue().label())))
                .sorted(Comparator.comparing((NodeInfo node) -> node.id.name)
                        .thenComparing(NodeInfo::sourceLabel).thenComparing(node -> node.id.source))
                .toList();
    }

    private static JsonObject node(State snapshot, NodeId id) {
        Source source = snapshot.sources.get(id.source);
        return source == null ? null : source.nodes.get(id.name);
    }

    JsonObject node(NodeId id) { return node(state, id); }

    Route route(String key) {
        State snapshot = state;
        NodeId id = snapshot.routes.get(key);
        return id == null ? null : new Route(id, node(snapshot, id));
    }

    int bindings(String sourceId) {
        return (int) state.routes.values().stream().filter(id -> id.source.equals(sourceId)).count();
    }

    synchronized void bind(String key, NodeId id) throws IOException {
        var routes = new TreeMap<>(state.routes);
        if (id == null) routes.remove(key);
        else {
            if (node(state, id) == null) throw new IOException("节点不可用");
            routes.put(key, id);
        }
        save(new State(state.sources, routes));
    }

    Imported add(String input) throws IOException {
        Location location = Location.parse(input);
        String existing = sourceAt(location);
        if (existing != null) return refresh(existing);
        var nodes = fetch(location);
        synchronized (this) {
            if (sourceAt(location) != null) throw new SourceConflict("该来源已存在，请选择刷新");
            String id = UUID.randomUUID().toString();
            put(id, new Source(location, "", nodes));
            return new Imported(id, nodes.size());
        }
    }

    Imported refresh(String id) throws IOException {
        Source source = requireSource(id);
        if (source.location.kind == Kind.LEGACY) throw new IOException("请为旧版导入指定来源");
        return update(id, source, source.location);
    }

    Imported replace(String id, String input) throws IOException {
        return update(id, requireSource(id), Location.parse(input));
    }

    private Imported update(String id, Source old, Location location) throws IOException {
        var nodes = fetch(location);
        synchronized (this) {
            if (state.sources.get(id) != old) throw new SourceConflict("来源已变更，请重试");
            String existing = sourceAt(location);
            if (existing != null && !existing.equals(id)) throw new SourceConflict("该来源已存在");
            put(id, new Source(location, old.alias, nodes));
            return new Imported(id, nodes.size());
        }
    }

    synchronized void rename(String id, String alias) throws IOException {
        Source source = requireSource(id);
        if (alias.length() > 64 || alias.chars().anyMatch(Character::isISOControl))
            throw new IOException("名称不可用");
        put(id, new Source(source.location, alias.strip(), source.nodes));
    }

    synchronized void remove(String id) throws IOException {
        var sources = new LinkedHashMap<>(state.sources);
        sources.remove(id);
        // Keep affected server bindings so that the next login cannot silently use a direct connection.
        save(new State(sources, state.routes));
    }

    private Source requireSource(String id) throws IOException {
        Source source = state.sources.get(id);
        if (source == null) throw new IOException("找不到该来源");
        return source;
    }

    private String sourceAt(Location location) {
        return state.sources.entrySet().stream().filter(e -> e.getValue().location.equals(location))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    private void put(String id, Source source) throws IOException {
        var sources = new LinkedHashMap<>(state.sources);
        sources.put(id, source);
        save(new State(sources, state.routes));
    }

    private void save(State next) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), "library-", ".tmp");
        try {
            Files.writeString(temp, JSON.toJson(next));
            try { Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, REPLACE_EXISTING); }
            state = next;
            revision++;
        } finally { Files.deleteIfExists(temp); }
    }

    private static Map<String, JsonObject> fetch(Location location) throws IOException {
        if (location.kind == Kind.FILE) {
            try (var in = Files.newInputStream(Path.of(location.value))) { return read(in); }
        }
        URI uri = URI.create(location.value);
        for (int i = 0; i < 5; i++) {
            var http = (HttpURLConnection) uri.toURL().openConnection();
            http.setConnectTimeout(8000);
            http.setReadTimeout(15000);
            http.setInstanceFollowRedirects(false);
            http.setRequestProperty("User-Agent", "mihomo/MineOpenProxy");
            try {
                int code = http.getResponseCode();
                if (code == 200) {
                    try (var in = http.getInputStream()) { return read(in); }
                }
                String redirect = http.getHeaderField("Location");
                if (code < 300 || code >= 400 || redirect == null) throw new IOException();
                URI next = uri.resolve(redirect);
                boolean https = "https".equalsIgnoreCase(next.getScheme());
                if ((!https && (!"http".equalsIgnoreCase(next.getScheme())
                        || "https".equalsIgnoreCase(uri.getScheme()))) || next.getHost() == null
                        || next.getUserInfo() != null) throw new IOException();
                uri = next;
            } finally { http.disconnect(); }
        }
        throw new IOException();
    }

    private static Map<String, JsonObject> read(InputStream in) throws IOException {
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
                    || Set.of("direct", "reject", "pass", "dns").contains(type.toLowerCase(Locale.ROOT))
                    || name.chars().anyMatch(Character::isISOControl)) continue;
            JsonObject node = JSON.toJsonTree(m).getAsJsonObject();
            // An imported label must never become part of a rule expression.
            node.addProperty("name", "MOP_OUT");
            if (parsed.put(name, node) != null) throw new IllegalArgumentException();
        }
        if (parsed.isEmpty()) throw new IllegalArgumentException();
        return parsed;
    }
}
