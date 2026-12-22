package io.mop;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class LibraryTest {
    @TempDir Path dir;
    static final String YAML = """
            mixed-port: 9999
            tun: {enable: true}
            proxies:
              - {name: '东京,1', type: socks5, server: 127.0.0.1, port: 8888}
              - {name: bypass, type: direct}
              - {name: 香港, type: http, server: example.org, port: 8889}
            rules: [MATCH,DIRECT]
            """;

    @Test void filesWithMatchingNamesStayIndependentWhenRefreshed() throws Exception {
        Library lib = new Library(dir);
        Path file = Files.writeString(dir.resolve("test.yml"), YAML);
        Path other = Files.writeString(dir.resolve("other.yml"), YAML.replace("8888", "7777"));
        var first = lib.add(file.toString());
        var second = lib.add(other.toString());
        assertEquals(2, first.count());
        assertEquals(4, lib.nodes().size());
        var firstNode = new Library.NodeId(first.id(), "东京,1");
        var secondNode = new Library.NodeId(second.id(), "东京,1");
        lib.bind("a:25565", firstNode);
        lib.bind("a:25566", secondNode);
        lib.rename(second.id(), "备用线路");

        Files.writeString(file, YAML.replace("8888", "9999"));
        assertEquals(first, lib.refresh(first.id()));
        lib = new Library(dir);
        assertEquals(firstNode, lib.route("a:25565").id());
        assertEquals("MOP_OUT", lib.route("a:25565").node().get("name").getAsString());
        assertEquals(9999, lib.route("a:25565").node().get("port").getAsInt());
        assertEquals(secondNode, lib.route("a:25566").id());
        assertEquals(7777, lib.route("a:25566").node().get("port").getAsInt());
        assertTrue(lib.nodes().stream().anyMatch(node -> node.sourceLabel().equals("备用线路")));
        assertNull(lib.route("b:25565"));
        lib.bind("a:25565", null);
        assertNull(new Library(dir).route("a:25565"));
        assertFalse(Files.readString(dir.resolve("library.json")).contains("mixed-port"));
    }

    @Test void subscriptionRefreshRemovalAndFailurePreserveBindings() throws Exception {
        var payload = new AtomicReference<>(YAML);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/private/feed", e -> {
            try (e) {
                byte[] body = payload.get().getBytes(StandardCharsets.UTF_8);
                e.sendResponseHeaders(200, body.length);
                e.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            Library lib = new Library(dir);
            var imported = lib.add("http://127.0.0.1:" + server.getAddress().getPort() + "/private/feed?secret=abcdef");
            assertEquals(2, imported.count());
            assertEquals("127.0.0.1", lib.sources().getFirst().detail());
            var chosen = new Library.NodeId(imported.id(), "东京,1");
            lib.bind("one", chosen);
            payload.set("proxies: []");
            assertThrows(IllegalArgumentException.class, () -> lib.refresh(imported.id()));
            assertNotNull(lib.route("one").node());
            payload.set(YAML.replace("东京,1", "东京,2"));
            lib.refresh(imported.id());
            assertEquals(chosen, lib.route("one").id());
            assertNull(lib.route("one").node());
            payload.set(YAML);
            lib.refresh(imported.id());
            assertNotNull(lib.route("one").node());

            lib.remove(imported.id());
            Library saved = new Library(dir);
            assertNotNull(saved.route("one"));
            assertNull(saved.route("one").node());
            assertTrue(saved.sources().isEmpty());
            assertFalse(Files.readString(dir.resolve("library.json")).contains("abcdef"));
        } finally { server.stop(0); }
    }

    @Test void migratesVersionOneAndPreservesBindingWhenSourceIsReplaced() throws Exception {
        Files.writeString(dir.resolve("library.json"), """
                {"nodes":{"东京,1":{"name":"MOP_OUT","type":"socks5","server":"127.0.0.1","port":8888}},
                 "routes":{"a:25565":"东京,1"}}
                """);
        Library lib = new Library(dir);
        var source = lib.sources().getFirst();
        assertEquals(Library.Kind.LEGACY, source.kind());
        assertEquals(source.id(), lib.route("a:25565").id().source());
        assertEquals("MOP_OUT", lib.route("a:25565").node().get("name").getAsString());
        Path file = Files.writeString(dir.resolve("new.yml"), YAML.replace("8888", "1111"));
        lib.replace(source.id(), file.toString());
        Library saved = new Library(dir);
        assertEquals(Library.Kind.FILE, saved.sources().getFirst().kind());
        assertEquals(source.id(), saved.route("a:25565").id().source());
        assertEquals(1111, saved.route("a:25565").node().get("port").getAsInt());
    }
}
