package me.cortex.voxy.client;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;

public final class ClientBiomeSeed {
    //Since 26.4 the server no longer sends the (obfuscated) biome seed to the client, in singleplayer we can still get it
    // from the integrated server, which keeps the world identifier (and thus the voxy save location) the same as before
    public static long get(ResourceKey<Level> dimension) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) {
            return 0;
        }
        var level = server.getLevel(dimension);
        if (level == null) {
            return 0;
        }
        return BiomeManager.obfuscateSeed(level.getSeed());
    }
}
