package com.aprism.loader.networking.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.aprism.loader.networking.AprismNetworkBridge;

/**
 * Intercepts incoming clientbound custom payloads and cancels vanilla's
 * unknown-payload handling when Aprism consumes the frame (v26.10-Alpha.8).
 *
 * @author AprismLab@StarsailsClover
 */
@Mixin(targets = "net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl")
public abstract class ClientCommonPacketListenerMixin {

    @Inject(
            method = "handleCustomPayload(Lnet/minecraft/network/protocol/common/ClientboundCustomPayloadPacket;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void aprism$handleCustomPayload(@Coerce Object packet, CallbackInfo ci) {
        if (AprismNetworkBridge.handleInboundPacket(this, packet)) {
            ci.cancel();
        }
    }
}