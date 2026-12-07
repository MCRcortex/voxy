package me.cortex.voxy.common.dh;

import org.tukaani.xz.XZInputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;

//Decoder for the distant horizons FullDataSourceV2 DTO (format version 3) as the server sends it
public final class DhFullDataDecoder {
    public static final int FORMAT_VERSION = 3;
    public static final int COMPRESSION_NONE = 0;
    public static final int COMPRESSION_LZMA2 = 3;
    public static final int COMPRESSION_ZSTD = 4;
    public static final int SIDE = 64;
    //Upper bound of any decompressed blob, the compressed size is attacker controlled
    public static final int MAX_DECOMPRESSED = 64 << 20;
    private static final int MAX_POINTS = 1 << 21;
    private static final int MAX_MAPPINGS = 1 << 20;
    private static final int XZ_MEMORY_LIMIT_KIB = 64 << 10;

    private DhFullDataDecoder() {}

    //The decoded section, the points of column (x,z) are the range [start[x*64+z], +count[x*64+z]) of the point arrays,
    // ordered top to bottom
    public static final class Section {
        public long pos;
        public int checksum;
        public int compressionMode;
        public boolean applyToParent, applyToChildren, regenerate;
        public long lastModified, created;
        public String[] mappings;
        public final int[] start = new int[SIDE * SIDE];
        public final int[] count = new int[SIDE * SIDE];
        //Index into mappings
        public int[] mapping = new int[0];
        public int[] height = new int[0];
        //Relative to the world min Y
        public int[] bottom = new int[0];
        //(blockLight<<4)|skyLight
        public int[] light = new int[0];
        public int size;

        public int sectionX() {
            return DhSectionPos.x(this.pos);
        }

        public int sectionZ() {
            return DhSectionPos.z(this.pos);
        }

        private void ensure(int extra) {
            int need = this.size + extra;
            if (need > this.mapping.length) {
                int n = Math.max(need, Math.min(this.mapping.length * 2, MAX_POINTS));
                this.mapping = Arrays.copyOf(this.mapping, n);
                this.height = Arrays.copyOf(this.height, n);
                this.bottom = Arrays.copyOf(this.bottom, n);
                this.light = Arrays.copyOf(this.light, n);
            }
        }
    }

    public static Section decode(byte[] dto) throws DhDecodeException {
        try {
            return decode0(dto);
        } catch (DhDecodeException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new DhDecodeException("malformed section: " + e);
        }
    }

    private static Section decode0(byte[] dto) throws DhDecodeException {
        var r = new DhCodec.Reader(dto);
        var s = new Section();
        s.pos = r.readLong();
        s.checksum = r.readInt();
        byte[][] blobs = new byte[8][];//5 column blobs, generation, world compression, mapping
        for (int i = 0; i < blobs.length; i++) {
            blobs[i] = r.readBytes(r.readInt());
        }
        int version = r.readByte() & 0xFF;
        s.compressionMode = r.readByte() & 0xFF;
        s.applyToParent = r.readBoolean();
        s.applyToChildren = r.readBoolean();
        s.regenerate = r.readBoolean();
        s.lastModified = r.readLong();
        s.created = r.readLong();
        if (r.remaining() != 0) throw new DhDecodeException("trailing bytes");
        if (version != FORMAT_VERSION) throw new DhDecodeException("unsupported format version " + version, true);
        if (DhSectionPos.detail(s.pos) != DhSectionPos.SECTION_DETAIL) {
            throw new DhDecodeException("unexpected detail level " + DhSectionPos.detail(s.pos));
        }
        if (s.compressionMode != COMPRESSION_NONE && s.compressionMode != COMPRESSION_LZMA2) {
            throw new DhDecodeException("unsupported compression mode " + s.compressionMode, true);
        }

        //The generation and world compression blobs are not needed
        s.mappings = readMappings(decompress(s.compressionMode, blobs[7]));
        //data, north (z=0), south (z=63), east (x=63), west (x=0)
        decodeBlob(decompress(s.compressionMode, blobs[0]), 0, 1, 63, 1, 63, s);
        decodeBlob(decompress(s.compressionMode, blobs[1]), 1, 0, 64, 0, 1, s);
        decodeBlob(decompress(s.compressionMode, blobs[2]), 2, 0, 64, 63, 64, s);
        decodeBlob(decompress(s.compressionMode, blobs[3]), 3, 63, 64, 0, 64, s);
        decodeBlob(decompress(s.compressionMode, blobs[4]), 4, 0, 1, 0, 64, s);
        return s;
    }

    public static byte[] decompress(int mode, byte[] in) throws DhDecodeException {
        if (mode == COMPRESSION_NONE) {
            if (in.length > MAX_DECOMPRESSED) throw new DhDecodeException("blob too large");
            return in;
        }
        if (mode != COMPRESSION_LZMA2) throw new DhDecodeException("unsupported compression mode " + mode, true);
        try (var xz = new XZInputStream(new ByteArrayInputStream(in), XZ_MEMORY_LIMIT_KIB)) {
            var out = new ByteArrayOutputStream(Math.min(in.length * 3 + 64, 1 << 20));
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = xz.read(buf)) != -1) {
                total += n;
                if (total > MAX_DECOMPRESSED) throw new DhDecodeException("decompressed blob too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new DhDecodeException("corrupt compressed blob: " + e);
        }
    }

    private static String[] readMappings(byte[] bytes) throws DhDecodeException {
        try {
            var in = new DataInputStream(new ByteArrayInputStream(bytes));
            int count = in.readInt();
            if (count < 0 || count > MAX_MAPPINGS || count * 2L > bytes.length) {
                throw new DhDecodeException("bad mapping count " + count);
            }
            String[] out = new String[count];
            for (int i = 0; i < count; i++) out[i] = in.readUTF();
            if (in.available() != 0) throw new DhDecodeException("mapping blob has trailing bytes");
            return out;
        } catch (IOException e) {
            throw new DhDecodeException("corrupt mapping blob: " + e);
        }
    }

    //Which blob carries column (x,z)
    private static int owner(int x, int z) {
        if (x >= 1 && x <= 62 && z >= 1 && z <= 62) return 0;
        if (z == 0) return 1;
        if (z == 63) return 2;
        if (x == 63) return 3;
        return 4;
    }

    //Decodes a column blob over a rectangle (x outer, z inner), appending the points to the section
    private static void decodeBlob(byte[] bytes, int blobIndex, int minX, int maxX, int minZ, int maxZ, Section s) throws DhDecodeException {
        var in = new VarReader(bytes);
        int columns = (maxX - minX) * (maxZ - minZ);
        int[] counts = new int[columns];
        long total = 0;
        for (int i = 0; i < columns; i++) {
            counts[i] = in.varint();
            if (counts[i] < 0) throw new DhDecodeException("negative column point count");
            total += counts[i];
            if (total > MAX_POINTS - s.size) throw new DhDecodeException("too many points");
        }
        int n = (int) total;
        int[] headers = new int[n];
        for (int i = 0; i < n; i++) headers[i] = in.varint();
        s.ensure(n);
        int base = s.size;
        for (int i = 0; i < n; i++) {
            int h = in.varint();
            if (h < 0) throw new DhDecodeException("negative point height");
            s.height[base + i] = h;
        }
        int previous = 0;
        for (int i = 0; i < n; i++) {
            int expected = previous - s.height[base + i];
            int bottom = expected;
            if ((headers[i] & 1) != 0) {
                int zigzag = in.varint();
                bottom += (zigzag >>> 1) ^ -(zigzag & 1);
            }
            s.bottom[base + i] = bottom;
            previous = bottom;
        }
        for (int i = 0; i < n; i++) {
            int mapping = headers[i] >>> 2;
            if (mapping >= s.mappings.length) throw new DhDecodeException("mapping index out of range");
            s.mapping[base + i] = mapping;
            s.light[base + i] = (headers[i] & 2) != 0 ? in.u8() : 0;
        }
        if (in.remaining() != 0) throw new DhDecodeException("column blob has trailing bytes");

        int p = base;
        int idx = 0;
        for (int x = minX; x < maxX; x++) {
            for (int z = minZ; z < maxZ; z++) {
                if (owner(x, z) == blobIndex) {
                    s.start[x * SIDE + z] = p;
                    s.count[x * SIDE + z] = counts[idx];
                }
                p += counts[idx++];
            }
        }
        s.size += n;
    }

    private static final class VarReader {
        private final byte[] bytes;
        private int pos;

        VarReader(byte[] bytes) {
            this.bytes = bytes;
        }

        int remaining() {
            return this.bytes.length - this.pos;
        }

        int u8() throws DhDecodeException {
            if (this.pos >= this.bytes.length) throw new DhDecodeException("column blob truncated");
            return this.bytes[this.pos++] & 0xFF;
        }

        //Unsigned LEB128, low group first
        int varint() throws DhDecodeException {
            int result = 0;
            for (int shift = 0; shift < 35; shift += 7) {
                int b = this.u8();
                result |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return result;
            }
            throw new DhDecodeException("varint too long");
        }
    }
}
