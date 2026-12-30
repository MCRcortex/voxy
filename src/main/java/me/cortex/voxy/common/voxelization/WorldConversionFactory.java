package me.cortex.voxy.common.voxelization;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import me.cortex.voxy.common.util.Pair;
import me.cortex.voxy.common.world.other.Mapper;
import net.caffeinemc.mods.lithium.common.world.chunk.LithiumHashPalette;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Holder;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;

import java.util.WeakHashMap;

public class WorldConversionFactory {
    private static final boolean LITHIUM_INSTALLED = FabricLoader.getInstance().isModLoaded("lithium");

    private static final class Cache {
        private final WeakHashMap<Mapper, Pair<Reference2IntOpenHashMap<BlockState>, Reference2IntOpenHashMap<Holder<Biome>>>> localMapping = new WeakHashMap<>();
        private int[] paletteCache = new int[1024];
        //private final int[] biomePaletteCache = new int[256];//if there are more then 256 biomes in 1 chunk section... well.. just no
        private Pair<Reference2IntOpenHashMap<BlockState>, Reference2IntOpenHashMap<Holder<Biome>>> getLocalMapping(Mapper mapper) {
            return this.localMapping.computeIfAbsent(mapper, (a_)->new Pair<>(new Reference2IntOpenHashMap<>(), new Reference2IntOpenHashMap<>(64)));
        }
        private int[] getPaletteCache(int size) {
            if (this.paletteCache.length < size) {
                this.paletteCache = new int[size];
            }
            return this.paletteCache;
        }
    }

    //TODO: create a mapping for world/mapper -> local mapping
    private static final ThreadLocal<Cache> THREAD_LOCAL = ThreadLocal.withInitial(Cache::new);

    private static boolean setupLithiumLocalPallet(Palette<BlockState> vp, Reference2IntOpenHashMap<BlockState> blockCache, Mapper mapper, int[] pc)  {
        if (vp instanceof LithiumHashPalette<BlockState>) {
            for (int i = 0; i < vp.getSize(); i++) {
                BlockState state = null;
                int blockId = -1;
                try { state = vp.valueFor(i); } catch (Exception e) {}
                if (state != null) {
                    blockId = blockCache.getOrDefault(state, -1);
                    if (blockId == -1) {
                        blockId = mapper.getIdForBlockState(state);
                        blockCache.put(state, blockId);
                    }
                }
                pc[i] = blockId;
            }
            return true;
        }
        return false;
    }

    private static int setupLocalPalette(Palette<BlockState> vp, Reference2IntOpenHashMap<BlockState> blockCache, Mapper mapper, int[] pc) {
        int c = vp.getSize();
        if (vp instanceof LinearPalette<BlockState>) {
            for (int i = 0; i < vp.getSize(); i++) {
                var state = vp.valueFor(i);
                int blockId = -1;
                if (state != null) {
                    blockId = blockCache.getOrDefault(state, -1);
                    if (blockId == -1) {
                        blockId = mapper.getIdForBlockState(state);
                        blockCache.put(state, blockId);
                    }
                }
                pc[i] = blockId;
            }
        } else if (vp instanceof HashMapPalette<BlockState> pal) {
            //var map = pal.map;
            //TODO: heavily optimize this by reading the map directly

            for (int i = 0; i < vp.getSize(); i++) {
                BlockState state = null;
                int blockId = -1;
                try { state = vp.valueFor(i); } catch (Exception e) {}
                if (state != null) {
                    blockId = blockCache.getOrDefault(state, -1);
                    if (blockId == -1) {
                        blockId = mapper.getIdForBlockState(state);
                        blockCache.put(state, blockId);
                    }
                }
                pc[i] = blockId;
            }

        } else if (vp instanceof SingleValuePalette<BlockState>) {
            int blockId = -1;
            var state = vp.valueFor(0);
            if (state != null) {
                blockId = blockCache.getOrDefault(state, -1);
                if (blockId == -1) {
                    blockId = mapper.getIdForBlockState(state);
                    blockCache.put(state, blockId);
                }
            }
            pc[0] = blockId;
        } else {
            if (!(LITHIUM_INSTALLED && setupLithiumLocalPallet(vp, blockCache, mapper, pc))) {
                throw new IllegalStateException("Unknown palette type: " + vp);
            }
        }
        return c;
    }

    public static VoxelizedSection convert(VoxelizedSection section,
                                           Mapper stateMapper,
                                           PalettedContainer<BlockState> blockContainer,
                                           PalettedContainerRO<Holder<Biome>> _biomeContainer,
                                           ILightingSupplier lightSupplier) {
        //Cheat by creating a local pallet then read the data directly
        var cache = THREAD_LOCAL.get();
        var mappingCache = cache.getLocalMapping(stateMapper);

        var data = section.section;

        var vp = blockContainer.data.palette;
        var pc = cache.getPaletteCache(vp.getSize());
        GlobalPalette<BlockState> bps = null;

        int pcc = 0;
        if (blockContainer.data.palette instanceof GlobalPalette<BlockState> _bps) {
            bps = _bps;
            pcc = bps.getSize();
        } else {
            pcc = setupLocalPalette(vp, mappingCache.left(), stateMapper, pc);
            pcc = Math.max(0,pcc-1);
        }

        if (_biomeContainer.bitsPerEntry() == 0) {
            var biome = stateMapper.getIdForBiome(_biomeContainer.get(0,0,0));
            singleBiomeFastPath(biome, section, blockContainer, bps, pc, pcc, stateMapper, lightSupplier);

        } else {
            if (!(_biomeContainer instanceof PalettedContainer<Holder<Biome>>)) {
                throw new IllegalArgumentException("Biome must be a grounded pallete type and not RO");
            }
            var biomeContainer = (PalettedContainer<Holder<Biome>>) _biomeContainer;
            if (biomeContainer.data.storage instanceof ZeroBitStorage) {
                //Dont think this is possible to ever hit?
                var biome = biomeContainer.data.palette.valueFor(0);
                singleBiomeFastPath(stateMapper.getIdForBiome(biome), section, blockContainer, bps, pc, pcc, stateMapper, lightSupplier);
            } else {
                multiBiomeSlowPath(biomeContainer, mappingCache.right(), section, blockContainer, bps, pc, pcc, stateMapper, lightSupplier);
            }
        }
        return section;
    }

    private static void multiBiomeSlowPath(PalettedContainerRO<Holder<Biome>> biomeContainer, Reference2IntOpenHashMap<Holder<Biome>> bCache, VoxelizedSection section, PalettedContainer<BlockState> blockContainer, GlobalPalette<BlockState> bps, int[] pc, int pcc, Mapper stateMapper, ILightingSupplier lightSupplier) {
        var data = section.section;
        int nonZeroCnt = 0;
        if (blockContainer.data.storage instanceof SimpleBitStorage bStor) {
            var bDat = bStor.getRaw();
            int iterPerLong = (64 / bStor.getBits()) - 1;

            int MSK = (1 << bStor.getBits()) - 1;
            int eBits = bStor.getBits();

            long sample = 0;
            int c = 0;
            int dec = 0;
            for (int i = 0; i <= 0xFFF; i++) {
                if (dec-- == 0) {
                    sample = bDat[c++];
                    dec = iterPerLong;
                }
                int bId;
                if (bps == null) {
                    bId = pc[Math.min((int) (sample & MSK), pcc)];
                } else {
                    bId = stateMapper.getIdForBlockState(bps.valueFor((int) (sample&MSK)));
                }
                sample >>>= eBits;

                byte light = lightSupplier.supply(i&0xF, (i>>8)&0xF, (i>>4)&0xF);
                nonZeroCnt += (bId != 0)?1:0;
                var bh = biomeContainer.get(i&0xF, (i>>8)&0xF, (i>>4)&0xF);
                var biome = bCache.getOrDefault(bh, -1);
                if (biome == -1) {
                    biome = stateMapper.getIdForBiome(bh);
                    bCache.put(bh, biome);
                }
                data[i] = Mapper.composeMappingId(light, bId, biome);
            }
        } else {
            if (!(blockContainer.data.storage instanceof ZeroBitStorage)) {
                throw new IllegalStateException();
            }
            int bId = pc[0];
            if (bId == 0) {//Its air
                for (int i = 0; i <= 0xFFF; i++) {
                    data[i] = Mapper.airWithLight(lightSupplier.supply(i&0xF, (i>>8)&0xF, (i>>4)&0xF));
                }
            } else {
                nonZeroCnt = 4096;
                for (int i = 0; i <= 0xFFF; i++) {
                    byte light = lightSupplier.supply(i&0xF, (i>>8)&0xF, (i>>4)&0xF);
                    var bh = biomeContainer.get(i&0xF, (i>>8)&0xF, (i>>4)&0xF);
                    var biome = bCache.getOrDefault(bh, -1);
                    if (biome == -1) {
                        biome = stateMapper.getIdForBiome(bh);
                        bCache.put(bh, biome);
                    }
                    data[i] = Mapper.composeMappingId(light, bId, biome);
                }
            }
        }
        section.lvl0NonAirCount = nonZeroCnt;
    }

    private static void singleBiomeFastPath(int biome, VoxelizedSection section, PalettedContainer<BlockState> blockContainer, GlobalPalette<BlockState> bps, int[] pc, int pcc, Mapper stateMapper, ILightingSupplier lightSupplier) {
        var data = section.section;
        int nonZeroCnt = 0;
        if (blockContainer.data.storage instanceof SimpleBitStorage bStor) {
            var bDat = bStor.getRaw();
            int iterPerLong = (64 / bStor.getBits()) - 1;

            int MSK = (1 << bStor.getBits()) - 1;
            int eBits = bStor.getBits();

            long sample = 0;
            int c = 0;
            int dec = 0;
            for (int i = 0; i <= 0xFFF; i++) {
                if (dec-- == 0) {
                    sample = bDat[c++];
                    dec = iterPerLong;
                }
                int bId;
                if (bps == null) {
                    bId = pc[Math.min((int) (sample & MSK), pcc)];
                } else {
                    bId = stateMapper.getIdForBlockState(bps.valueFor((int) (sample&MSK)));
                }
                sample >>>= eBits;

                byte light = lightSupplier.supply(i&0xF, (i>>8)&0xF, (i>>4)&0xF);
                nonZeroCnt += (bId != 0)?1:0;
                data[i] = Mapper.composeMappingId(light, bId, biome);
            }
        } else {
            if (!(blockContainer.data.storage instanceof ZeroBitStorage)) {
                throw new IllegalStateException();
            }
            int bId = pc[0];
            if (bId == 0) {//Its air
                for (int i = 0; i <= 0xFFF; i++) {
                    data[i] = Mapper.airWithLight(lightSupplier.supply(i&0xF, (i>>8)&0xF, (i>>4)&0xF));
                }
            } else {
                nonZeroCnt = 4096;
                for (int i = 0; i <= 0xFFF; i++) {
                    byte light = lightSupplier.supply(i&0xF, (i>>8)&0xF, (i>>4)&0xF);
                    data[i] = Mapper.composeMappingId(light, bId, biome);
                }
            }
        }
        section.lvl0NonAirCount = nonZeroCnt;
    }

    //Support for other mods etc that use this entry point
    @Deprecated(forRemoval = true)
    public static void mipSection(VoxelizedSection section, Mapper mapper) {
        WorldVoxilizedSectionMipper.mipSection(section, mapper);
    }
}
