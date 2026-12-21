package io.mop.hooks;

import io.mop.MineOpenProxy;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.*;
import io.netty.handler.proxy.Socks5ProxyHandler;
import java.net.InetAddress;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(Connection.class)
abstract class SocketRoute {
    @ModifyArg(method = "connect", at = @At(value = "INVOKE",
            target = "Lio/netty/bootstrap/Bootstrap;handler(Lio/netty/channel/ChannelHandler;)Lio/netty/bootstrap/AbstractBootstrap;"), index = 0)
    private static ChannelHandler mop$install(ChannelHandler initializer) {
        return MineOpenProxy.decorate(initializer);
    }

    // Vanilla starts ticking as soon as connect completes. The local TCP socket
    // can be ready before Minecraft receives channelActive or SOCKS finishes.
    @Redirect(method = "connect", at = @At(value = "INVOKE",
            target = "Lio/netty/bootstrap/Bootstrap;connect(Ljava/net/InetAddress;I)Lio/netty/channel/ChannelFuture;"))
    private static ChannelFuture mop$ready(Bootstrap bootstrap, InetAddress address, int port) {
        ChannelFuture transport = bootstrap.connect(address, port);
        if (!MineOpenProxy.routing()) return transport;
        Channel channel = transport.channel();
        ChannelPromise ready = channel.newPromise();
        ready.addListener(f -> { if (!f.isSuccess()) channel.close(); });
        transport.addListener(f -> {
            if (!f.isSuccess()) {
                ready.tryFailure(f.cause());
                return;
            }
            Socks5ProxyHandler socks = channel.pipeline().get(Socks5ProxyHandler.class);
            if (socks == null) {
                ready.tryFailure(new IllegalStateException("代理初始化失败"));
                return;
            }
            socks.connectFuture().addListener(tunnel -> {
                if (tunnel.isSuccess()) ready.trySuccess();
                else ready.tryFailure(tunnel.cause());
            });
        });
        return ready;
    }
}
