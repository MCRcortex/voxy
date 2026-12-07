package me.cortex.voxy.common.dh;

//Packed section position: detail level in bits 0..7, x in 8..35, z in 36..63 (28 bit two's complement)
public final class DhSectionPos {
    //Only detail level 6 sections (64x64 blocks, 4x4 chunks) are served
    public static final int SECTION_DETAIL = 6;

    private DhSectionPos() {}

    public static long pack(int detail, int x, int z) {
        return (detail & 0xFFL) | ((x & 0xFFFFFFFL) << 8) | ((z & 0xFFFFFFFL) << 36);
    }

    public static int detail(long pos) {
        return (int) (pos & 0xFF);
    }

    public static int x(long pos) {
        return (int) ((pos << 28) >> 36);
    }

    public static int z(long pos) {
        return (int) (pos >> 36);
    }

    //The distance metric the server uses to range check requests, in chunks
    public static int chunkDistance(int sectionX, int sectionZ, int chunkX, int chunkZ) {
        return Math.max(Math.abs(sectionX * 4 + 2 - chunkX), Math.abs(sectionZ * 4 + 2 - chunkZ));
    }
}
