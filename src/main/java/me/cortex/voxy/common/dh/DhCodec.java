package me.cortex.voxy.common.dh;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

//Distant horizons plugin message codec (big endian). Every body is short protocolVersion, short messageId, fields
public final class DhCodec {
    public static final int PROTOCOL_VERSION = 17;
    public static final String CHANNEL = "distant_horizons:msg";

    public static final int ID_CLOSE_REASON = 1;
    public static final int ID_LEVEL_INIT = 2;
    public static final int ID_REQUEST_LEVEL_INIT = 3;
    public static final int ID_SESSION_CONFIG = 4;
    public static final int ID_CANCEL = 5;
    public static final int ID_EXCEPTION = 6;
    public static final int ID_FULL_DATA_SOURCE_REQUEST = 7;
    public static final int ID_FULL_DATA_SOURCE_RESPONSE = 8;
    public static final int ID_FULL_DATA_PARTIAL_UPDATE = 9;
    public static final int ID_FULL_DATA_SPLIT = 10;

    private DhCodec() {}

    public sealed interface Result {}
    public record Ok(DhMessage message) implements Result {}
    //The server speaks another protocol revision, the body was not read
    public record VersionMismatch(int serverVersion) implements Result {}
    //Unknown id or a body that does not parse, the message is dropped
    public record Invalid(String reason) implements Result {}

    //Encodes the messages a client sends (and the ones the client can receive that share ids, for symmetry)
    public static byte[] encode(DhMessage message) {
        try {
            var bytes = new ByteArrayOutputStream(64);
            var out = new DataOutputStream(bytes);
            out.writeShort(PROTOCOL_VERSION);
            switch (message) {
                case DhMessage.CloseReason m -> {
                    out.writeShort(ID_CLOSE_REASON);
                    writeString(out, m.reason());
                }
                case DhMessage.LevelInit m -> {
                    out.writeShort(ID_LEVEL_INIT);
                    writeString(out, m.dimension());
                    writeString(out, m.serverKey());
                    writeString(out, m.levelKey());
                    out.writeLong(m.serverTimeMs());
                }
                case DhMessage.RequestLevelInit m -> {
                    out.writeShort(ID_REQUEST_LEVEL_INIT);
                    writeString(out, m.dimension());
                }
                case DhMessage.SessionConfig m -> {
                    out.writeShort(ID_SESSION_CONFIG);
                    out.writeByte(m.generatorPlan());
                    out.writeInt(m.maxGenerationRequestDistance());
                    out.writeInt(m.generationCenterChunkX());
                    out.writeInt(m.generationCenterChunkZ());
                    out.writeInt(m.generationMaxChunkRadius());
                    out.writeInt(m.generationRequestRateLimit());
                    out.writeBoolean(m.realTimeUpdatesEnabled());
                    out.writeInt(m.realTimeUpdateRadiusChunks());
                    out.writeBoolean(m.syncOnLoadEnabled());
                    out.writeInt(m.maxSyncOnLoadDistance());
                    out.writeInt(m.syncOnLoadRateLimit());
                    out.writeInt(m.playerBandwidthLimitKBps());
                }
                case DhMessage.Cancel m -> {
                    out.writeShort(ID_CANCEL);
                    out.writeInt(m.tracker());
                }
                case DhMessage.Failure m -> {
                    out.writeShort(ID_EXCEPTION);
                    out.writeInt(m.tracker());
                    out.writeInt(m.type());
                    writeString(out, m.message());
                }
                case DhMessage.FullDataSourceRequest m -> {
                    out.writeShort(ID_FULL_DATA_SOURCE_REQUEST);
                    out.writeInt(m.tracker());
                    writeString(out, m.levelKey());
                    out.writeLong(m.sectionPos());
                    out.writeBoolean(m.clientTimestampMs() != null);
                    if (m.clientTimestampMs() != null) out.writeLong(m.clientTimestampMs());
                }
                case DhMessage.FullDataSourceResponse m -> {
                    out.writeShort(ID_FULL_DATA_SOURCE_RESPONSE);
                    out.writeInt(m.tracker());
                    out.writeBoolean(m.hasData());
                    if (m.hasData()) {
                        out.writeInt(m.bufferId());
                        out.writeInt(0);//No beacons
                    }
                }
                case DhMessage.FullDataPartialUpdate m -> {
                    out.writeShort(ID_FULL_DATA_PARTIAL_UPDATE);
                    writeString(out, m.levelKey());
                    out.writeInt(m.bufferId());
                    out.writeInt(0);
                }
                case DhMessage.FullDataSplit m -> {
                    out.writeShort(ID_FULL_DATA_SPLIT);
                    out.writeInt(m.bufferId());
                    out.writeInt(m.data().length);
                    out.write(m.data());
                    out.writeBoolean(m.isFirst());
                }
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);//Cannot happen, in memory stream
        }
    }

    private static void writeString(DataOutputStream out, String str) throws IOException {
        byte[] raw = str.getBytes(StandardCharsets.UTF_8);
        if (raw.length > 0xFFFF) throw new IllegalArgumentException("String longer than 65535 bytes");
        out.writeShort(raw.length);
        out.write(raw);
    }

    //Decodes the messages a server sends, never throws
    public static Result decode(byte[] bytes) {
        try {
            var r = new Reader(bytes);
            int version = r.readUnsignedShort();
            if (version != PROTOCOL_VERSION) return new VersionMismatch(version);
            int id = r.readUnsignedShort();
            DhMessage msg = switch (id) {
                case ID_CLOSE_REASON -> new DhMessage.CloseReason(r.readString());
                case ID_LEVEL_INIT -> new DhMessage.LevelInit(r.readString(), r.readString(), r.readString(), r.readLong());
                case ID_SESSION_CONFIG -> new DhMessage.SessionConfig(
                        r.readByte(), r.readInt(), r.readInt(), r.readInt(), r.readInt(), r.readInt(),
                        r.readBoolean(), r.readInt(), r.readBoolean(), r.readInt(), r.readInt(), r.readInt());
                case ID_EXCEPTION -> new DhMessage.Failure(r.readInt(), r.readInt(), r.readString());
                case ID_FULL_DATA_SOURCE_RESPONSE -> {
                    int tracker = r.readInt();
                    if (r.readBoolean()) {
                        int buffer = r.readInt();
                        r.readInt();//Beacon count, beacons and anything after are ignored
                        yield new DhMessage.FullDataSourceResponse(tracker, true, buffer);
                    }
                    yield new DhMessage.FullDataSourceResponse(tracker, false, -1);
                }
                case ID_FULL_DATA_PARTIAL_UPDATE -> {
                    String level = r.readString();
                    int buffer = r.readInt();
                    r.readInt();
                    yield new DhMessage.FullDataPartialUpdate(level, buffer);
                }
                case ID_FULL_DATA_SPLIT -> {
                    int buffer = r.readInt();
                    int len = r.readInt();
                    yield new DhMessage.FullDataSplit(buffer, r.readBytes(len), r.readBoolean());
                }
                default -> null;
            };
            if (msg == null) return new Invalid("unexpected message id " + id);
            return new Ok(msg);
        } catch (DhDecodeException e) {
            return new Invalid(e.getMessage());
        } catch (RuntimeException e) {
            return new Invalid(e.toString());
        }
    }

    //Bounds checked big endian reader
    static final class Reader {
        private final byte[] data;
        private int pos;

        Reader(byte[] data) {
            this.data = data;
        }

        int remaining() {
            return this.data.length - this.pos;
        }

        private void need(int n) throws DhDecodeException {
            if (n < 0 || this.remaining() < n) {
                throw new DhDecodeException("truncated message: need " + n + " bytes, have " + this.remaining());
            }
        }

        int readByte() throws DhDecodeException {
            this.need(1);
            return this.data[this.pos++];
        }

        boolean readBoolean() throws DhDecodeException {
            return this.readByte() != 0;
        }

        int readUnsignedShort() throws DhDecodeException {
            this.need(2);
            int v = ((this.data[this.pos] & 0xFF) << 8) | (this.data[this.pos + 1] & 0xFF);
            this.pos += 2;
            return v;
        }

        int readInt() throws DhDecodeException {
            this.need(4);
            int v = 0;
            for (int i = 0; i < 4; i++) v = (v << 8) | (this.data[this.pos + i] & 0xFF);
            this.pos += 4;
            return v;
        }

        long readLong() throws DhDecodeException {
            return ((long) this.readInt() << 32) | (this.readInt() & 0xFFFFFFFFL);
        }

        byte[] readBytes(int n) throws DhDecodeException {
            this.need(n);
            byte[] out = Arrays.copyOfRange(this.data, this.pos, this.pos + n);
            this.pos += n;
            return out;
        }

        String readString() throws DhDecodeException {
            int n = this.readUnsignedShort();
            this.need(n);
            String s = new String(this.data, this.pos, n, StandardCharsets.UTF_8);
            this.pos += n;
            return s;
        }
    }
}
