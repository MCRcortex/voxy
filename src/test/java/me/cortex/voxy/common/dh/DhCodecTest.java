package me.cortex.voxy.common.dh;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

public class DhCodecTest {
    @FunctionalInterface
    private interface Body {
        void write(DataOutputStream out) throws IOException;
    }

    private static byte[] msg(int version, int id, Body body) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.writeShort(version);
            out.writeShort(id);
            body.write(out);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static byte[] msg(int id, Body body) {
        return msg(17, id, body);
    }

    private static void str(DataOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeShort(b.length);
        out.write(b);
    }

    private static DhMessage decodeOk(byte[] bytes) {
        var r = DhCodec.decode(bytes);
        assertInstanceOf(DhCodec.Ok.class, r, r.toString());
        return ((DhCodec.Ok) r).message();
    }

    @Test
    void encodeCloseReason() {
        assertArrayEquals(msg(1, o -> str(o, "bye é")), DhCodec.encode(new DhMessage.CloseReason("bye é")));
    }

    @Test
    void encodeRequestLevelInit() {
        assertArrayEquals(msg(3, o -> str(o, "minecraft:overworld")), DhCodec.encode(new DhMessage.RequestLevelInit("minecraft:overworld")));
    }

    @Test
    void encodeSessionConfig() {
        var cfg = new DhMessage.SessionConfig(0, 512, -1, 2, 3, 32, true, 512, false, 100, 64, 7);
        assertArrayEquals(msg(4, o -> {
            o.writeByte(0);
            o.writeInt(512);
            o.writeInt(-1);
            o.writeInt(2);
            o.writeInt(3);
            o.writeInt(32);
            o.writeBoolean(true);
            o.writeInt(512);
            o.writeBoolean(false);
            o.writeInt(100);
            o.writeInt(64);
            o.writeInt(7);
        }), DhCodec.encode(cfg));
    }

    @Test
    void encodeCancel() {
        assertArrayEquals(msg(5, o -> o.writeInt(-5)), DhCodec.encode(new DhMessage.Cancel(-5)));
    }

    @Test
    void encodeFullDataSourceRequest() {
        long pos = DhSectionPos.pack(6, -3, 9);
        assertArrayEquals(msg(7, o -> {
            o.writeInt(42);
            str(o, "key");
            o.writeLong(pos);
            o.writeBoolean(false);
        }), DhCodec.encode(new DhMessage.FullDataSourceRequest(42, "key", pos, null)));
        assertArrayEquals(msg(7, o -> {
            o.writeInt(43);
            str(o, "key");
            o.writeLong(pos);
            o.writeBoolean(true);
            o.writeLong(123456789012L);
        }), DhCodec.encode(new DhMessage.FullDataSourceRequest(43, "key", pos, 123456789012L)));
    }

    @Test
    void sectionPosPacking() {
        long pos = DhSectionPos.pack(6, -1, -(1 << 27));
        assertEquals(6, DhSectionPos.detail(pos));
        assertEquals(-1, DhSectionPos.x(pos));
        assertEquals(-(1 << 27), DhSectionPos.z(pos));
        pos = DhSectionPos.pack(6, (1 << 27) - 1, 12345);
        assertEquals((1 << 27) - 1, DhSectionPos.x(pos));
        assertEquals(12345, DhSectionPos.z(pos));
        //bit layout: detail 0..7, x 8..35, z 36..63
        assertEquals(6L | (5L << 8) | (7L << 36), DhSectionPos.pack(6, 5, 7));
        assertEquals(Math.max(Math.abs(4 * 4 + 2 - 3), Math.abs(-4 + 2 - 10)), DhSectionPos.chunkDistance(4, -1, 3, 10));
    }

    @Test
    void decodeCloseReason() {
        assertEquals(new DhMessage.CloseReason("shutting down"), decodeOk(msg(1, o -> str(o, "shutting down"))));
    }

    @Test
    void decodeLevelInit() {
        assertEquals(new DhMessage.LevelInit("minecraft:overworld", "srv", "lvl", 99L), decodeOk(msg(2, o -> {
            str(o, "minecraft:overworld");
            str(o, "srv");
            str(o, "lvl");
            o.writeLong(99L);
        })));
    }

    @Test
    void decodeSessionConfig() {
        var expected = new DhMessage.SessionConfig(3, 1, 2, 3, 4, 5, true, 6, true, 7, 8, 9);
        assertEquals(expected, decodeOk(msg(4, o -> {
            o.writeByte(3);
            o.writeInt(1);
            o.writeInt(2);
            o.writeInt(3);
            o.writeInt(4);
            o.writeInt(5);
            o.writeBoolean(true);
            o.writeInt(6);
            o.writeBoolean(true);
            o.writeInt(7);
            o.writeInt(8);
            o.writeInt(9);
        })));
    }

    @Test
    void decodeException() {
        assertEquals(new DhMessage.Failure(7, 1, "too far"), decodeOk(msg(6, o -> {
            o.writeInt(7);
            o.writeInt(1);
            str(o, "too far");
        })));
    }

    @Test
    void decodeResponse() {
        assertEquals(new DhMessage.FullDataSourceResponse(5, false, -1), decodeOk(msg(8, o -> {
            o.writeInt(5);
            o.writeBoolean(false);
        })));
        //Beacons and trailing bytes are ignored
        assertEquals(new DhMessage.FullDataSourceResponse(6, true, 77), decodeOk(msg(8, o -> {
            o.writeInt(6);
            o.writeBoolean(true);
            o.writeInt(77);
            o.writeInt(2);
            o.write(new byte[]{1, 2, 3, 4, 5});
        })));
    }

    @Test
    void decodePartialUpdate() {
        assertEquals(new DhMessage.FullDataPartialUpdate("lvl", 12), decodeOk(msg(9, o -> {
            str(o, "lvl");
            o.writeInt(12);
            o.writeInt(0);
        })));
    }

    @Test
    void decodeSplit() {
        var m = (DhMessage.FullDataSplit) decodeOk(msg(10, o -> {
            o.writeInt(3);
            o.writeInt(4);
            o.write(new byte[]{9, 8, 7, 6});
            o.writeBoolean(true);
        }));
        assertEquals(3, m.bufferId());
        assertArrayEquals(new byte[]{9, 8, 7, 6}, m.data());
        assertTrue(m.isFirst());
    }

    @Test
    void versionMismatch() {
        var r = DhCodec.decode(msg(18, 1, o -> str(o, "x")));
        assertEquals(new DhCodec.VersionMismatch(18), r);
        assertEquals(new DhCodec.VersionMismatch(16), DhCodec.decode(msg(16, 1, o -> {})));
    }

    @Test
    void malformedIsDroppedNotThrown() {
        assertInstanceOf(DhCodec.Invalid.class, DhCodec.decode(new byte[0]));
        assertInstanceOf(DhCodec.Invalid.class, DhCodec.decode(new byte[]{0}));
        assertInstanceOf(DhCodec.Invalid.class, DhCodec.decode(msg(99, o -> {})));
        //Client only ids are not valid from a server
        assertInstanceOf(DhCodec.Invalid.class, DhCodec.decode(msg(3, o -> str(o, "x"))));
        //Negative / oversized split length
        assertInstanceOf(DhCodec.Invalid.class, DhCodec.decode(msg(10, o -> {
            o.writeInt(1);
            o.writeInt(-1);
        })));
        assertInstanceOf(DhCodec.Invalid.class, DhCodec.decode(msg(10, o -> {
            o.writeInt(1);
            o.writeInt(Integer.MAX_VALUE);
            o.write(new byte[8]);
        })));
        //String length longer than the buffer
        assertInstanceOf(DhCodec.Invalid.class, DhCodec.decode(msg(1, o -> {
            o.writeShort(500);
            o.write(new byte[3]);
        })));
    }

    @Test
    void everyTruncationIsInvalid() {
        byte[][] full = {
                msg(2, o -> {
                    str(o, "d");
                    str(o, "s");
                    str(o, "l");
                    o.writeLong(1);
                }),
                msg(4, o -> {
                    o.writeByte(0);
                    for (int i = 0; i < 5; i++) o.writeInt(i);
                    o.writeBoolean(true);
                    o.writeInt(1);
                    o.writeBoolean(true);
                    o.writeInt(1);
                    o.writeInt(1);
                    o.writeInt(1);
                }),
                msg(6, o -> {
                    o.writeInt(1);
                    o.writeInt(2);
                    str(o, "m");
                }),
                msg(8, o -> {
                    o.writeInt(1);
                    o.writeBoolean(true);
                    o.writeInt(2);
                    o.writeInt(0);
                }),
                msg(9, o -> {
                    str(o, "l");
                    o.writeInt(1);
                    o.writeInt(0);
                }),
                msg(10, o -> {
                    o.writeInt(1);
                    o.writeInt(2);
                    o.write(new byte[2]);
                    o.writeBoolean(false);
                }),
        };
        for (byte[] f : full) {
            assertInstanceOf(DhCodec.Ok.class, DhCodec.decode(f));
            for (int len = 0; len < f.length; len++) {
                var r = DhCodec.decode(Arrays.copyOf(f, len));
                assertFalse(r instanceof DhCodec.Ok, "truncated to " + len + " bytes of " + f.length);
            }
        }
    }
}
