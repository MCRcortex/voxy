package me.cortex.voxy.common.dh;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.XZ;
import org.tukaani.xz.XZOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class DhFullDataDecoderTest {
    record P(int mapping, int height, int bottom, int light) {}

    //Fixture builder: a port of the server's ColumnTable.encode, keyed by x*64+z, points top to bottom
    static final class Table {
        final Map<Integer, List<P>> cols = new HashMap<>();

        Table add(int x, int z, P... points) {
            this.cols.computeIfAbsent(x * 64 + z, k -> new ArrayList<>()).addAll(List.of(points));
            return this;
        }

        byte[] encode(int minX, int maxX, int minZ, int maxZ) {
            var out = new ByteArrayOutputStream();
            List<P> all = new ArrayList<>();
            for (int x = minX; x < maxX; x++) {
                for (int z = minZ; z < maxZ; z++) {
                    var l = this.cols.getOrDefault(x * 64 + z, List.of());
                    varint(out, l.size());
                    all.addAll(l);
                }
            }
            int previous = 0;
            for (var p : all) {
                boolean discontinuous = p.bottom != previous - p.height;
                varint(out, (p.mapping << 2) | (p.light != 0 ? 2 : 0) | (discontinuous ? 1 : 0));
                previous = p.bottom;
            }
            for (var p : all) varint(out, p.height);
            previous = 0;
            for (var p : all) {
                int expected = previous - p.height;
                if (p.bottom != expected) {
                    int delta = p.bottom - expected;
                    varint(out, (delta << 1) ^ (delta >> 31));
                }
                previous = p.bottom;
            }
            for (var p : all) if (p.light != 0) out.write(p.light);
            return out.toByteArray();
        }
    }

    static void varint(ByteArrayOutputStream out, int v) {
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    static byte[] compress(int mode, byte[] raw) {
        if (mode == 0) return raw;
        try {
            var sink = new ByteArrayOutputStream();
            try (var xz = new XZOutputStream(sink, new LZMA2Options(3), XZ.CHECK_CRC64)) {
                xz.write(raw);
            }
            return sink.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static byte[] mappingBlob(String... entries) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.writeInt(entries.length);
            for (var e : entries) out.writeUTF(e);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static final String[] MAPPINGS = {
            "minecraft:plains_DH-BSW_AIR",
            "minecraft:plains_DH-BSW_minecraft:stone",
            "minecraft:forest_DH-BSW_minecraft:oak_log_STATE_{axis:y}",
    };

    static byte[] dto(Table t, int mode, long pos, int version, boolean trailing, String[] mappings) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.writeLong(pos);
            out.writeInt(0xCAFE);
            int[][] rects = {{1, 63, 1, 63}, {0, 64, 0, 1}, {0, 64, 63, 64}, {63, 64, 0, 64}, {0, 1, 0, 64}};
            for (var r : rects) {
                byte[] blob = compress(mode, t.encode(r[0], r[1], r[2], r[3]));
                out.writeInt(blob.length);
                out.write(blob);
            }
            for (int i = 0; i < 2; i++) {//generation and world compression blobs
                byte[] g = compress(mode, new byte[]{1, 2, 3});
                out.writeInt(g.length);
                out.write(g);
            }
            byte[] m = compress(mode, mappingBlob(mappings));
            out.writeInt(m.length);
            out.write(m);
            out.writeByte(version);
            out.writeByte(mode);
            out.writeBoolean(true);
            out.writeBoolean(false);
            out.writeBoolean(true);
            out.writeLong(1234567L);
            out.writeLong(7654321L);
            if (trailing) out.writeByte(0);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static final long POS = DhSectionPos.pack(6, -4, 11);

    static Table sample() {
        return new Table()
                //Continuous from 0 downwards is "expected", so first point is discontinuous
                .add(5, 5, new P(1, 20, 100, 0x5F), new P(2, 10, 90, 0), new P(1, 30, 60, 0xF0))
                //Gap between points (discontinuous), negative bottom
                .add(7, 9, new P(1, 5, 200, 0x0F), new P(2, 5, -20, 0x11))
                .add(62, 62, new P(2, 1, 0, 0))
                .add(1, 1, new P(1, 400, 3, 0xFF))
                //Edges
                .add(0, 0, new P(1, 1, 1, 0x12))
                .add(0, 33, new P(2, 7, 70, 0x34))
                .add(63, 33, new P(1, 8, 80, 0x56))
                .add(33, 63, new P(2, 9, 90, 0x78))
                .add(33, 0, new P(1, 10, 10, 0x9A))
                .add(63, 0, new P(2, 11, 11, 0xBC))
                .add(63, 63, new P(1, 12, 12, 0xDE))
                .add(0, 63, new P(2, 13, 13, 0xF1));
    }

    static List<P> col(DhFullDataDecoder.Section s, int x, int z) {
        int key = x * 64 + z;
        var l = new ArrayList<P>();
        for (int i = s.start[key]; i < s.start[key] + s.count[key]; i++) {
            l.add(new P(s.mapping[i], s.height[i], s.bottom[i], s.light[i]));
        }
        return l;
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void decodesColumns(int mode) throws DhDecodeException {
        var t = sample();
        var s = DhFullDataDecoder.decode(dto(t, mode, POS, 3, false, MAPPINGS));
        assertEquals(POS, s.pos);
        assertEquals(-4, s.sectionX());
        assertEquals(11, s.sectionZ());
        assertEquals(0xCAFE, s.checksum);
        assertEquals(mode, s.compressionMode);
        assertTrue(s.applyToParent);
        assertFalse(s.applyToChildren);
        assertTrue(s.regenerate);
        assertEquals(1234567L, s.lastModified);
        assertEquals(7654321L, s.created);
        assertArrayEquals(MAPPINGS, s.mappings);
        for (int x = 0; x < 64; x++) {
            for (int z = 0; z < 64; z++) {
                assertEquals(t.cols.getOrDefault(x * 64 + z, List.of()), col(s, x, z), "column " + x + "," + z);
            }
        }
        //Light byte is (blockLight<<4)|skyLight, bottoms are relative to world min Y and may be discontinuous
        assertEquals(new P(1, 20, 100, 0x5F), col(s, 5, 5).get(0));
        assertEquals(new P(2, 5, -20, 0x11), col(s, 7, 9).get(1));
    }

    @Test
    void emptySection() throws DhDecodeException {
        var s = DhFullDataDecoder.decode(dto(new Table(), 3, POS, 3, false, MAPPINGS));
        assertEquals(0, s.size);
        for (int i = 0; i < 4096; i++) assertEquals(0, s.count[i]);
    }

    @Test
    void rejectsWrongFormatVersion() {
        var e = assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(dto(sample(), 0, POS, 2, false, MAPPINGS)));
        assertTrue(e.isUnsupported());
    }

    @Test
    void rejectsTrailingBytes() {
        assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(dto(sample(), 0, POS, 3, true, MAPPINGS)));
    }

    @Test
    void rejectsWrongDetailLevel() {
        assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(dto(sample(), 0, DhSectionPos.pack(5, 0, 0), 3, false, MAPPINGS)));
    }

    @Test
    void rejectsUnsupportedCompression() {
        var bytes = dto(sample(), 0, POS, 3, false, MAPPINGS);
        bytes[bytes.length - 20] = 4;//compression byte
        var e = assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(bytes));
        assertTrue(e.isUnsupported());
        assertTrue(e.getMessage().contains("compression"), e.getMessage());
    }

    @Test
    void rejectsMappingIndexOutOfRange() {
        var t = new Table().add(5, 5, new P(3, 4, 4, 0));
        assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(dto(t, 0, POS, 3, false, MAPPINGS)));
    }

    @Test
    void rejectsCorruptCompression() {
        var bytes = dto(sample(), 3, POS, 3, false, MAPPINGS);
        //Flip bytes inside the first blob (starts after pos(8)+checksum(4)+len(4))
        for (int i = 16; i < 40; i++) bytes[i] ^= 0x5A;
        assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(bytes));
    }

    @Test
    void truncatedIsRejectedNotThrown() {
        var bytes = dto(sample(), 3, POS, 3, false, MAPPINGS);
        for (int len = 0; len < bytes.length; len += 7) {
            int l = len;
            assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(java.util.Arrays.copyOf(bytes, l)));
        }
    }

    @Test
    void hugeBlobLengthDoesNotAllocate() {
        var bytes = dto(new Table(), 0, POS, 3, false, MAPPINGS);
        //First blob length field at offset 12
        bytes[12] = 0x7F;
        assertThrows(DhDecodeException.class, () -> DhFullDataDecoder.decode(bytes));
    }
}
