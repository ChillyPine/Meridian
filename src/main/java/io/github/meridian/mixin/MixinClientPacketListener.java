package io.github.meridian.mixin;

import io.github.meridian.events.MeridianEvents;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Hooks sit just after ensureRunningOnSameThread: on the netty thread that call reschedules
// the packet and throws, so these fire once, on the client thread, before the packet is
// applied (an entity's position codec still holds its old base). Add a handler here when a
// feature needs another packet type.
@Mixin(ClientPacketListener.class)
public class MixinClientPacketListener {

    private static final String ENSURE_THREAD =
        "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleMoveEntity", at = @At(value = "INVOKE", target = ENSURE_THREAD, shift = At.Shift.AFTER))
    private void meridian$onMoveEntity(ClientboundMoveEntityPacket packet, CallbackInfo ci) {
        MeridianEvents.INSTANCE.getPacket().fire(packet);
    }

    @Inject(method = "handleParticleEvent", at = @At(value = "INVOKE", target = ENSURE_THREAD, shift = At.Shift.AFTER))
    private void meridian$onParticles(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
        MeridianEvents.INSTANCE.getPacket().fire(packet);
    }
}
