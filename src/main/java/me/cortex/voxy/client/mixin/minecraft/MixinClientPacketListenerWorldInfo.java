package me.cortex.voxy.client.mixin.minecraft;

import me.cortex.voxy.client.MultiplayerWorldFingerprint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundSetDefaultSpawnPositionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Feeds the world spawn and world border the server sends into the multiplayer world fingerprint. */
@Mixin(ClientPacketListener.class)
public class MixinClientPacketListenerWorldInfo {
    @Inject(method = "handleSetSpawn", at = @At("TAIL"))
    private void voxy$onSetSpawn(ClientboundSetDefaultSpawnPositionPacket packet, CallbackInfo ci) {
        var level = Minecraft.getInstance().level;
        if (level != null) {
            MultiplayerWorldFingerprint.onSpawn(level, packet.respawnData());
        }
    }

    @Inject(method = "handleInitializeBorder", at = @At("TAIL"))
    private void voxy$onInitializeBorder(ClientboundInitializeBorderPacket packet, CallbackInfo ci) {
        var level = Minecraft.getInstance().level;
        if (level != null) {
            MultiplayerWorldFingerprint.onBorder(level, packet.getNewCenterX(), packet.getNewCenterZ(), packet.getNewSize());
        }
    }
}
