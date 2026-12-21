package io.mop.hooks;

import io.mop.MineOpenProxy;
import io.netty.channel.ChannelFuture;
import java.net.InetSocketAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.Connection;
import net.minecraft.server.network.EventLoopGroupHolder;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(targets = "net.minecraft.client.gui.screens.ConnectScreen$1")
abstract class JoinRoute {
    @Shadow @Final private ServerAddress val$hostAndPort;

    @Redirect(method = "run", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/Connection;connect(Ljava/net/InetSocketAddress;Lnet/minecraft/server/network/EventLoopGroupHolder;Lnet/minecraft/network/Connection;)Lio/netty/channel/ChannelFuture;"))
    private ChannelFuture mop$join(InetSocketAddress target, EventLoopGroupHolder group, Connection connection) {
        return MineOpenProxy.route(val$hostAndPort, () -> Connection.connect(target, group, connection));
    }
}
