package com.aprism.loader.networking.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.aprism.loader.networking.AprismNetworkBridge;

/**
 * Intercepts incoming serverbound custom payloads on the game packet
 * listener. In 26.2 {@code ServerGamePacketListenerImpl} overrides
 * {@code handleCustomPayload} with a no-op and does not delegate to
 * {@code ServerCommonPacketListenerImpl}, so injecting the superclass alone
 * never runs for a real player connection (v26.10-Alpha.8).
 *
 * @author AprismLab@StarsailsClover
 */
@Mixin(targets = "net.minecraft.server.network.ServerGamePacketListenerImpl")
public abstract class ServerCommonPacketListenerMixin {

    @Inject(
            method = "handleCustomPayload(Lnet/minecraft/network/protocol/common/ServerboundCustomPayloadPacket;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void aprism$handleCustomPayload(@Coerce Object packet, CallbackInfo ci) {
        if (AprismNetworkBridge.handleInboundPacket(this, packet)) {
            ci.cancel();
        }
    }
}