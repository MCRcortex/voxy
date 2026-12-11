package me.cortex.voxy.commonImpl.mixin.minecraft;

import me.cortex.voxy.commonImpl.IWorldGetIdentifier;
import me.cortex.voxy.commonImpl.WorldIdentifier;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.dimension.DimensionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Level.class)
public abstract class MixinWorld implements IWorldGetIdentifier {
    @Shadow public abstract ResourceKey<Level> dimension();
    @Shadow public abstract Holder<DimensionType> dimensionTypeRegistration();

    @Unique
    private WorldIdentifier identifier;
    @Unique
    private boolean identifierComputed;

    //Since 26.4 the Level constructor no longer receives the (obfuscated) biome seed, so the identifier is computed lazily
    // once the level is fully constructed. Server levels still know their seed, client levels only know it in singleplayer
    @Unique
    private long voxy$getBiomeSeed() {
        if ((Object)this instanceof ServerLevel serverLevel) {
            return BiomeManager.obfuscateSeed(serverLevel.getSeed());
        }
        //Only client levels reach here, so the client class is never loaded on a dedicated server
        return me.cortex.voxy.client.ClientBiomeSeed.get(this.dimension());
    }

    @Override
    public WorldIdentifier voxy$getIdentifier() {
        if (!this.identifierComputed) {
            var key = this.dimension();
            if (key != null) {
                var dimensionEntry = this.dimensionTypeRegistration();
                this.identifier = new WorldIdentifier(key, this.voxy$getBiomeSeed(), dimensionEntry == null?null:dimensionEntry.unwrapKey().orElse(null));
            } else {
                this.identifier = null;
            }
            this.identifierComputed = true;
        }
        return this.identifier;
    }
}
