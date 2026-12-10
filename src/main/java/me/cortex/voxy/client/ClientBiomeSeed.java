package me.cortex.voxy.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;

public final class ClientBiomeSeed {
    public static long of(Level level) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        var serverLevel = server == null ? null : server.getLevel(level.dimension());
        return serverLevel == null ? 0 : BiomeManager.obfuscateSeed(serverLevel.getSeed());
    }
}
