package io.mop;

import com.google.gson.JsonObject;
import io.netty.channel.ChannelHandler;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

import java.nio.file.*;
import java.util.Locale;
import java.util.function.Supplier;

public final class MineOpenProxy implements ClientModInitializer {
    static Library library;
    static CoreInstaller installer;
    private static CorePool pool;
    static CoreProbe probe;
    private static final ScopedValue<JsonObject> ROUTE = ScopedValue.newInstance();

    @Override public void onInitializeClient() {
        Path home = FabricLoader.getInstance().getConfigDir().resolve("mineopenproxy").toAbsolutePath();
        try { library = new Library(home); installer = new CoreInstaller(home); }
        catch (Exception e) { throw new IllegalStateException("无法读取 " + home.resolve("library.json"), e); }
        pool = new CorePool(home, installer.binary.toString());
        probe = new CoreProbe(home, installer.binary.toString());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            probe.close();
            pool.close();
        }));
    }

    static String key(ServerAddress address) {
        String host = address.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return host + ":" + address.getPort();
    }

    public static boolean assigned(ServerAddress address) {
        return library.route(key(address)) != null;
    }

    public static <T> T route(ServerAddress address, Supplier<T> connect) {
        Library.Route route = library.route(key(address));
        if (route == null) return connect.get();
        if (route.node() == null) throw new IllegalStateException("绑定的代理节点已不可用，请重新选择");
        if (!installer.ready()) throw new IllegalStateException("请先在服务器代理设置中安装 mihomo 核心");
        return ScopedValue.where(ROUTE, route.node()).call(connect::get);
    }

    public static boolean routing() { return ROUTE.isBound(); }

    public static ChannelHandler decorate(ChannelHandler original) {
        return ROUTE.isBound() ? pool.wrap(ROUTE.get(), original) : original;
    }
}
