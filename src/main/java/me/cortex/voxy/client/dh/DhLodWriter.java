package me.cortex.voxy.client.dh;

import me.cortex.voxy.common.dh.DhFullDataDecoder;
import me.cortex.voxy.common.voxelization.VoxelizedSection;
import me.cortex.voxy.common.voxelization.WorldVoxilizedSectionMipper;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.common.world.WorldUpdater;
import me.cortex.voxy.common.world.other.Mapper;
import me.cortex.voxy.commonImpl.importers.DhMappingParser;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

//Writes decoded distant horizons sections into a voxy world engine, same approach as DHImporter.readColumnData.
// Not thread safe, owned by the receiver thread
final class DhLodWriter {
    private final Registry<Biome> biomes;
    private final Registry<Block> blocks;
    private final int bottomOfWorld;
    private final int worldHeightSections;
    private final long[] storage;
    private final VoxelizedSection section = VoxelizedSection.createEmpty();
    private DhMappingParser parser;
    private WorldEngine parserEngine;

    DhLodWriter(Level level) {
        this.biomes = level.registryAccess().lookupOrThrow(Registries.BIOME);
        this.blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
        this.bottomOfWorld = level.getMinY();
        this.worldHeightSections = (level.getHeight() + 15) / 16;
        this.storage = new long[64 * 16 * this.worldHeightSections * 16];
    }

    //loadedMask bit (chunkX*4+chunkZ) set means that chunk of the section is loaded on the client, so it is skipped.
    // Returns false if aborted
    boolean write(WorldEngine engine, DhFullDataDecoder.Section dto, int loadedMask, BooleanSupplier abort) {
        if (this.parserEngine != engine) {
            this.parser = new DhMappingParser(engine.getMapper(), this.biomes, this.blocks);
            this.parserEngine = engine;
        }
        long[] mapping = new long[dto.mappings.length];
        for (int i = 0; i < mapping.length; i++) {
            try {
                mapping[i] = this.parser.parse(dto.mappings[i]);
            } catch (RuntimeException e) {
                mapping[i] = 0;//Unparsable entries are air
            }
        }

        final int maxY = this.worldHeightSections * 16;
        final long[] storage = this.storage;
        final int Msk = 0b11111111_00_1111_0000_0000;
        final int iMsk1 = (~Msk) + 1;
        for (int cx = 0; cx < 4; cx++) {
            Arrays.fill(storage, 0);
            for (int lx = 0; lx < 16; lx++) {
                int x = cx * 16 + lx;
                for (int z = 0; z < 64; z++) {
                    if ((loadedMask & (1 << (cx * 4 + (z >> 4)))) != 0) continue;
                    int bPos = Integer.expand(lx, 0b00_00_0000_0000_1111) |
                               Integer.expand(z, 0b00_11_0000_1111_0000);
                    int col = x * DhFullDataDecoder.SIDE + z;
                    for (int p = dto.start[col], end = p + dto.count[col]; p < end; p++) {
                        long mEntry = Mapper.withLight(mapping[dto.mapping[p]], dto.light[p]);
                        int startY = Math.max(dto.bottom[p], 0);
                        int endY = (int) Math.min((long) dto.bottom[p] + dto.height[p], maxY);
                        if (startY >= endY) continue;
                        startY = Integer.expand(startY, Msk);
                        endY = Integer.expand(endY, Msk);
                        for (int y = startY; y != endY; y = (y + iMsk1) & Msk) {
                            storage[y + bPos] = mEntry;
                        }
                    }
                }
            }
            for (int sz = 0; sz < 4; sz++) {
                if ((loadedMask & (1 << (cx * 4 + sz))) != 0) continue;
                for (int sy = 0; sy < this.worldHeightSections; sy++) {
                    if (abort.getAsBoolean()) return false;
                    int base = (sz | (sy << 2)) << 12;
                    int nonAirCount = 0;
                    final var dat = this.section.section;
                    for (int i = 0; i < 4096; i++) {
                        nonAirCount += Mapper.isAir(dat[i] = storage[i + base]) ? 0 : 1;
                    }
                    this.section.lvl0NonAirCount = nonAirCount;

                    WorldVoxilizedSectionMipper.mipSection(this.section, engine.getMapper());

                    this.section.setPosition(dto.sectionX() * 4 + cx, sy + (this.bottomOfWorld >> 4), dto.sectionZ() * 4 + sz);
                    WorldUpdater.insertUpdate(engine, this.section);
                }
            }
        }
        return true;
    }
}
