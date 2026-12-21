package io.mop;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.*;
import java.nio.file.*;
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

    @Test void fileRoundTripAndIsolation() throws Exception {
        Library lib = new Library(dir);
        Path file = Files.writeString(dir.resolve("test.yml"), YAML);
        assertEquals(2, lib.load(file.toString()));
        lib.bind("a:25565", "东京,1");
        lib.bind("a:25566", "香港");
        lib = new Library(dir);
        assertEquals("MOP_OUT", lib.lookup("a:25565").get("name").getAsString());
        assertEquals("香港", lib.selected("a:25566"));
        assertNull(lib.lookup("b:25565"));
        lib.bind("a:25565", null);
        assertNull(new Library(dir).lookup("a:25565"));
        assertFalse(Files.readString(dir.resolve("library.json")).contains("mixed-port"));
    }

    @Test void subscriptionAndInvalidUpdate() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/feed", e -> {
            try (e) {
                byte[] body = YAML.getBytes();
                e.sendResponseHeaders(200, body.length);
                e.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            Library lib = new Library(dir);
            assertEquals(2, lib.load("http://127.0.0.1:" + server.getAddress().getPort() + "/feed?secret=abcdef"));
            assertThrows(IllegalArgumentException.class, () -> lib.read(new ByteArrayInputStream("proxies: []".getBytes())));
            assertEquals(2, lib.names().size());
            assertFalse(Files.readString(dir.resolve("library.json")).contains("abcdef"));
        } finally { server.stop(0); }
    }
}
