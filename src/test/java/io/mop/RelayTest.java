package io.mop;

import com.google.gson.JsonObject;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class RelayTest {
    @TempDir Path dir;

    @Test void missingCoreNeverConnectsDirectly() {
        try (var pool = new CorePool(dir, dir.resolve("absent").toString())) {
            assertThrows(IllegalStateException.class, () -> pool.wrap(new JsonObject(), new ChannelInboundHandlerAdapter()));
        }
    }

    @Test @Timeout(20) void realCoreForwardsToChosenSocksNode() throws Exception {
        String path = System.getenv("MIHOMO_TEST_BIN");
        Assumptions.assumeTrue(path != null);
        try (var upstream = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var pool = new CorePool(dir, path)) {
            upstream.setSoTimeout(8000);
            var result = CompletableFuture.supplyAsync(() -> {
                try (Socket client = upstream.accept()) {
                    client.setSoTimeout(5000);
                    var in = new DataInputStream(client.getInputStream());
                    var out = client.getOutputStream();
                    assertEquals(5, in.readUnsignedByte());
                    in.skipNBytes(in.readUnsignedByte());
                    out.write(new byte[]{5,0});
                    assertArrayEquals(new byte[]{5,1,0,1,(byte)192,0,2,9}, in.readNBytes(8));
                    assertEquals(25565, in.readUnsignedShort());
                    out.write(new byte[]{5,0,0,1,127,0,0,1,0,1});
                    return in.readInt();
                } catch (IOException e) { throw new UncheckedIOException(e); }
            });
            var lib = new Library(dir);
            Path file = Files.writeString(dir.resolve("relay.yml"),
                    LibraryTest.YAML.replace("8888", "" + upstream.getLocalPort()));
            var source = lib.add(file.toString());
            lib.bind("test", new Library.NodeId(source.id(), "东京,1"));
            var group = new NioEventLoopGroup(1);
            try {
                var channel = new Bootstrap().group(group).channel(NioSocketChannel.class)
                        .handler(pool.wrap(lib.route("test").node(), new ChannelInboundHandlerAdapter()))
                        .connect("192.0.2.9", 25565).sync().channel();
                channel.writeAndFlush(Unpooled.buffer().writeInt(987654)).sync();
                assertEquals(987654, result.get(10, TimeUnit.SECONDS));
                channel.close().sync();
            } finally { group.shutdownGracefully(0, 1, TimeUnit.SECONDS).sync(); }
        }
    }
}
