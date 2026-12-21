package io.mop.hooks;

import io.mop.MineOpenProxy;
import java.net.InetSocketAddress;
import net.minecraft.client.multiplayer.*;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.Connection;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.util.debugchart.LocalSampleLogger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerStatusPinger.class)
abstract class StatusRoute {
    @Redirect(method = "pingServer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/Connection;connectToServer(Ljava/net/InetSocketAddress;Lnet/minecraft/server/network/EventLoopGroupHolder;Lnet/minecraft/util/debugchart/LocalSampleLogger;)Lnet/minecraft/network/Connection;"))
    private Connection mop$ping(InetSocketAddress target, EventLoopGroupHolder group, LocalSampleLogger logger,
                                ServerData data, Runnable update, Runnable pong, EventLoopGroupHolder holder) {
        return MineOpenProxy.route(ServerAddress.parseString(data.ip),
                () -> Connection.connectToServer(target, group, logger));
    }

    @Inject(method = "pingLegacyServer", at = @At("HEAD"), cancellable = true)
    private void mop$noDirectRetry(InetSocketAddress target, ServerAddress original, ServerData data,
                                   EventLoopGroupHolder group, CallbackInfo ci) {
        if (MineOpenProxy.assigned(original)) ci.cancel();
    }
}
