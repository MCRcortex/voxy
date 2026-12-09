package me.cortex.voxy.client.dh;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.cortex.voxy.client.VoxyClientInstance;
import me.cortex.voxy.client.config.VoxyConfig;
import me.cortex.voxy.common.Logger;
import me.cortex.voxy.common.dh.*;
import me.cortex.voxy.commonImpl.VoxyCommon;
import me.cortex.voxy.commonImpl.WorldIdentifier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

//One distant horizons protocol session with a server. All state is touched on the client thread only, the receiver thread
// decodes and writes sections and reports back via Minecraft.execute
public final class DhClientSession {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("Voxy");
    private static final int MAX_BUFFER_BYTES = 32 << 20;
    private static final int MAX_OPEN_BUFFERS = 256;
    private static final int MAX_SECTION_RADIUS = 256;
    private static final int MAX_QUEUED_WRITES = 32;
    private static final int SCAN_INTERVAL_TICKS = 10;
    private static final long SAVE_INTERVAL_MS = 60_000;
    private static final long RATE_LIMIT_RETRY_MS = 1000;
    private static final long RETRY_MIN_MS = 5000;
    private static final long RETRY_MAX_MS = 60_000;

    public enum State {
        HANDSHAKE, ACTIVE, DISABLED_BY_SERVER, PAUSED, CLOSED
    }

    private record Pending(long pos, boolean sync) {}

    //Per Minecraft level state
    private static final class LevelState {
        final ClientLevel level;
        final WorldIdentifier id;
        final String dimension;
        final Path worldDir;
        final DhLodWriter writer;
        String levelKey;
        DhSyncStore store;
        volatile boolean dropped;//Set on the client thread when the player leaves this level, queued writes for it are skipped
        final LongOpenHashSet done = new LongOpenHashSet();
        final LongOpenHashSet outOfRange = new LongOpenHashSet();
        final Long2LongOpenHashMap retryAt = new Long2LongOpenHashMap();
        final Long2IntOpenHashMap retryDelay = new Long2IntOpenHashMap();
        final Int2ObjectOpenHashMap<Pending> pending = new Int2ObjectOpenHashMap<>();
        final LongOpenHashSet pendingPos = new LongOpenHashSet();
        int generationInFlight, syncInFlight;
        int firstIncompleteRing;
        int playerSectionX = Integer.MIN_VALUE, playerSectionZ = Integer.MIN_VALUE;

        LevelState(ClientLevel level, WorldIdentifier id, Path worldDir) {
            this.level = level;
            this.id = id;
            this.dimension = level.dimension().identifier().toString();
            this.worldDir = worldDir;
            this.writer = new DhLodWriter(level);
        }
    }

    private final Minecraft mc;
    private final VoxyClientInstance instance;
    private final ExecutorService receiver = Executors.newSingleThreadExecutor(r -> {
        var t = new Thread(r, "Voxy DH Receiver");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean closed;
    private State state = State.HANDSHAKE;
    private boolean terminal;//Closed by the server or a protocol problem, do not restart on this connection
    private DhMessage.SessionConfig config;
    private LevelState level;
    private int nextTracker = 1;
    private int queuedWrites;
    private int tickCounter;
    private long lastSaveMs = System.currentTimeMillis();
    private boolean warnedSplitting, warnedUnsupported;
    private final LinkedHashMap<Integer, ByteArrayOutputStream> buffers = new LinkedHashMap<>();
    private long sectionsReceived, bytesReceived;

    DhClientSession(Minecraft mc, VoxyClientInstance instance) {
        this.mc = mc;
        this.instance = instance;
    }

    public boolean isClosed() {
        return this.closed;
    }

    //True if this connection should not start another session
    boolean isTerminal() {
        return this.terminal;
    }

    private int renderDistanceChunks() {
        return Math.max(1, (int) (VoxyConfig.CONFIG.sectionRenderDistance * 32));
    }

    void start() {
        if (this.mc.level != null) {
            this.switchLevel(this.mc.level);
        } else {
            this.sendSessionConfig();
        }
    }

    //Negotiates the session again. Behind a proxy a backend switch keeps this connection (and this session) but the new
    // backend has no session for us, and refuses every request until it receives a config. Wait for its reply before
    // requesting, its limits may differ from the previous backend's.
    private void sendSessionConfig() {
        this.config = null;
        if (this.state != State.CLOSED) this.state = State.HANDSHAKE;
        int rd = this.renderDistanceChunks();
        this.send(new DhMessage.SessionConfig(DhMessage.SessionConfig.PLAN_SURFACE_THEN_CHUNKS,
                rd, 0, 0, 0, 32, true, rd, true, rd, 64, 0));
    }

    private void send(DhMessage message) {
        try {
            if (!this.closed && ClientPlayNetworking.canSend(DhPayload.TYPE)) {
                ClientPlayNetworking.send(new DhPayload(DhCodec.encode(message)));
            }
        } catch (RuntimeException e) {
            LOG.debug("Failed to send distant horizons message", e);
        }
    }

    // ---- Level handling ----

    private void switchLevel(ClientLevel newLevel) {
        this.dropLevel();
        this.buffers.clear();
        if (newLevel == null) return;
        var id = WorldIdentifier.of(newLevel);
        if (id == null) return;
        this.level = new LevelState(newLevel, id, this.instance.getStorageBasePath().resolve(id.getWorldId()));
        this.sendSessionConfig();
        this.send(new DhMessage.RequestLevelInit(this.level.dimension));
    }

    private void dropLevel() {
        var ls = this.level;
        if (ls == null) return;
        this.level = null;
        ls.dropped = true;
        for (int tracker : ls.pending.keySet()) {
            this.send(new DhMessage.Cancel(tracker));
        }
        if (ls.store != null) ls.store.saveIfDirty();
    }

    // ---- Incoming ----

    void onPayload(byte[] bytes) {
        if (this.closed) return;
        try {
            var result = DhCodec.decode(bytes);
            if (result instanceof DhCodec.Ok ok) {
                this.onMessage(ok.message());
            } else if (result instanceof DhCodec.VersionMismatch vm) {
                DhClient.warnOnce("Distant Horizons protocol mismatch: the server speaks version " + vm.serverVersion()
                        + ", voxy speaks " + DhCodec.PROTOCOL_VERSION + ". "
                        + (vm.serverVersion() > DhCodec.PROTOCOL_VERSION ? "The server is newer, update voxy" : "The server is older, the server needs updating")
                        + ". Server LODs are disabled for this connection");
                this.terminal = true;
                this.stop();
            } else if (result instanceof DhCodec.Invalid inv) {
                LOG.debug("Dropped malformed distant horizons message: {}", inv.reason());
            }
        } catch (RuntimeException e) {
            LOG.debug("Distant horizons message handling failed", e);
        }
    }

    private void onMessage(DhMessage message) {
        switch (message) {
            case DhMessage.CloseReason m -> {
                Logger.info("Distant horizons server closed the session: " + m.reason());
                this.terminal = true;
                this.stop();
            }
            case DhMessage.SessionConfig m -> {
                this.config = m;
                if (m.generatorPlan() == DhMessage.SessionConfig.PLAN_DISABLED) {
                    if (this.state != State.DISABLED_BY_SERVER) Logger.info("Distant horizons server LODs are disabled for this player");
                    this.state = State.DISABLED_BY_SERVER;
                } else if (this.state == State.HANDSHAKE || this.state == State.DISABLED_BY_SERVER) {
                    this.state = State.ACTIVE;
                }
            }
            case DhMessage.LevelInit m -> {
                var ls = this.level;
                if (ls == null || !ls.dimension.equals(m.dimension()) || ls.levelKey != null) return;
                ls.levelKey = m.levelKey();
                ls.store = DhSyncStore.load(ls.worldDir, ls.levelKey);
            }
            case DhMessage.Failure m -> this.onFailure(m);
            case DhMessage.FullDataSplit m -> this.onSplit(m);
            case DhMessage.FullDataSourceResponse m -> this.onResponse(m);
            case DhMessage.FullDataPartialUpdate m -> this.onPartialUpdate(m);
            default -> {}
        }
    }

    private void onSplit(DhMessage.FullDataSplit m) {
        var existing = this.buffers.get(m.bufferId());
        if (m.isFirst()) {
            this.buffers.remove(m.bufferId());
            if (this.buffers.size() >= MAX_OPEN_BUFFERS) {
                var it = this.buffers.keySet().iterator();
                LOG.debug("Too many open distant horizons buffers, dropping buffer {}", it.next());
                it.remove();
            }
            existing = new ByteArrayOutputStream(Math.max(64, m.data().length * 2));
            this.buffers.put(m.bufferId(), existing);
        } else if (existing == null) {
            LOG.debug("Distant horizons split for unknown buffer {}", m.bufferId());
            return;
        }
        if (existing.size() + (long) m.data().length > MAX_BUFFER_BYTES) {
            LOG.debug("Distant horizons buffer {} exceeds the size cap, dropping", m.bufferId());
            this.buffers.remove(m.bufferId());
            return;
        }
        existing.writeBytes(m.data());
        this.bytesReceived += m.data().length;
    }

    private byte[] takeBuffer(int bufferId) {
        var b = this.buffers.remove(bufferId);
        return b == null ? null : b.toByteArray();
    }

    private void onResponse(DhMessage.FullDataSourceResponse m) {
        var ls = this.level;
        Pending p = ls == null ? null : ls.pending.remove(m.tracker());
        byte[] data = m.hasData() ? this.takeBuffer(m.bufferId()) : null;
        if (p == null) return;//Cancelled or from a previous level
        this.release(ls, p);
        if (!m.hasData()) {
            ls.done.add(p.pos);//Up to date or nothing to send
            return;
        }
        if (data == null) {
            this.retry(ls, p.pos);
            return;
        }
        this.submitWrite(ls, data, p.pos);
    }

    private void onPartialUpdate(DhMessage.FullDataPartialUpdate m) {
        byte[] data = this.takeBuffer(m.bufferId());
        var ls = this.level;
        if (data == null || ls == null || ls.levelKey == null || !ls.levelKey.equals(m.levelKey())) return;
        if (data.length < 8) return;
        this.submitWrite(ls, data, Long.MIN_VALUE);
    }

    private void onFailure(DhMessage.Failure m) {
        var ls = this.level;
        Pending p = ls == null ? null : ls.pending.remove(m.tracker());
        if (p == null) return;
        this.release(ls, p);
        switch (m.type()) {
            case DhMessage.Failure.RATE_LIMITED -> ls.retryAt.put(p.pos, System.currentTimeMillis() + RATE_LIMIT_RETRY_MS);
            case DhMessage.Failure.REQUEST_OUT_OF_RANGE -> ls.outOfRange.add(p.pos);
            case DhMessage.Failure.SECTION_REQUIRES_SPLITTING -> {
                ls.done.add(p.pos);
                if (!this.warnedSplitting) {
                    this.warnedSplitting = true;
                    Logger.warn("Distant horizons server requires section splitting, which is not supported: " + m.message());
                }
            }
            default -> this.retry(ls, p.pos);
        }
    }

    private void release(LevelState ls, Pending p) {
        ls.pendingPos.remove(p.pos);
        if (p.sync) ls.syncInFlight--;
        else ls.generationInFlight--;
    }

    //Backoff 5s doubling to 60s
    private void retry(LevelState ls, long pos) {
        int delay = ls.retryDelay.get(pos);
        delay = delay == 0 ? (int) RETRY_MIN_MS : (int) Math.min(delay * 2L, RETRY_MAX_MS);
        ls.retryDelay.put(pos, delay);
        ls.retryAt.put(pos, System.currentTimeMillis() + delay);
    }

    // ---- Writing ----

    private void submitWrite(LevelState ls, byte[] dto, long expectedPos) {
        long pos = 0;
        for (int i = 0; i < 8; i++) pos = (pos << 8) | (dto[i] & 0xFF);
        if (expectedPos != Long.MIN_VALUE && pos != expectedPos) {
            LOG.debug("Distant horizons section position mismatch");
            this.retry(ls, expectedPos);
            return;
        }
        if (DhSectionPos.detail(pos) != DhSectionPos.SECTION_DETAIL) return;
        final long secPos = pos;
        final int mask = loadedMask(ls.level, DhSectionPos.x(pos), DhSectionPos.z(pos));
        final boolean tracked = expectedPos != Long.MIN_VALUE;
        this.queuedWrites++;
        this.receiver.execute(() -> {
            long modified = 0;
            boolean ok = false;
            try {
                if (!this.closed) {
                    var section = DhFullDataDecoder.decode(dto);
                    modified = section.lastModified;
                    ok = this.write(ls, section, mask);
                }
            } catch (DhDecodeException e) {
                if (e.isUnsupported()) {
                    DhClient.warnOnce("Distant Horizons server sent unsupported data (" + e.getMessage() + "), those sections are skipped");
                } else {
                    LOG.debug("Dropped malformed distant horizons section: {}", e.getMessage());
                }
            } catch (Throwable t) {
                LOG.debug("Distant horizons write failed", t);
            }
            final boolean fOk = ok;
            final long fModified = modified;
            this.mc.execute(() -> this.onWriteDone(ls, secPos, tracked, fOk, fModified));
        });
    }

    //Receiver thread
    private boolean write(LevelState ls, DhFullDataDecoder.Section section, int mask) {
        var inst = VoxyCommon.getInstance();
        //A level that was left must not be written, or reopened after voxy has released its world engine
        if (ls.dropped || inst != this.instance || !inst.isIngestEnabled(ls.id)) return false;
        var engine = inst.getOrCreate(ls.id, true);
        if (engine == null) return false;
        try {
            if (!engine.isLive()) return false;
            return ls.writer.write(engine, section, mask, () -> this.closed || ls.dropped || !engine.isLive());
        } finally {
            if (engine.isLive()) engine.releaseRef();
        }
    }

    private void onWriteDone(LevelState ls, long pos, boolean tracked, boolean ok, long modified) {
        this.queuedWrites--;
        if (this.closed || this.level != ls || ls.store == null) return;
        if (ok) {
            this.sectionsReceived++;
            ls.done.add(pos);
            ls.retryDelay.remove(pos);
            ls.store.put(pos, modified);
        } else if (tracked) {
            this.retry(ls, pos);
        }
    }

    //Bit (chunkX*4+chunkZ) set when that chunk of the section is loaded on the client, voxy ingests those itself
    private static int loadedMask(ClientLevel level, int sx, int sz) {
        var cs = level.getChunkSource();
        int mask = 0;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                if (cs.hasChunk(sx * 4 + x, sz * 4 + z)) mask |= 1 << (x * 4 + z);
            }
        }
        return mask;
    }

    // ---- Tick ----

    void tick() {
        if (this.closed) return;
        if (VoxyCommon.getInstance() != this.instance || !VoxyConfig.CONFIG.serverLodEnabled) {
            this.stop();
            return;
        }
        var mcLevel = this.mc.level;
        var player = this.mc.player;
        if (mcLevel == null || player == null) return;
        if (this.level == null || this.level.level != mcLevel) {
            this.switchLevel(mcLevel);
        }
        var ls = this.level;
        if (ls == null) return;
        this.tickCounter++;

        long now = System.currentTimeMillis();
        if (now - this.lastSaveMs > SAVE_INTERVAL_MS) {
            this.lastSaveMs = now;
            if (ls.store != null) ls.store.saveIfDirty();
        }

        if (this.state == State.PAUSED && this.instance.isIngestEnabled(ls.id)) this.state = State.ACTIVE;
        if (this.state == State.ACTIVE && !this.instance.isIngestEnabled(ls.id)) this.state = State.PAUSED;

        if (this.state == State.ACTIVE && this.config != null && ls.levelKey != null && ls.store != null
                && this.tickCounter % SCAN_INTERVAL_TICKS == 0 && this.queuedWrites < MAX_QUEUED_WRITES) {
            var pos = player.blockPosition();
            this.scan(ls, pos.getX() >> 4, pos.getZ() >> 4, now);
        }
    }

    private void scan(LevelState ls, int pcx, int pcz, long now) {
        var cfg = this.config;
        int psx = Math.floorDiv(pcx, 4);
        int psz = Math.floorDiv(pcz, 4);
        if (psx != ls.playerSectionX || psz != ls.playerSectionZ) {
            ls.playerSectionX = psx;
            ls.playerSectionZ = psz;
            ls.outOfRange.clear();
            ls.firstIncompleteRing = 0;
        }
        if (!ls.retryAt.isEmpty()) {
            boolean expired = false;
            for (var it = ls.retryAt.long2LongEntrySet().iterator(); it.hasNext(); ) {
                if (it.next().getLongValue() <= now) {
                    it.remove();
                    expired = true;
                }
            }
            if (expired) ls.firstIncompleteRing = 0;
        }

        int genBudget = cfg.generationRequestRateLimit() - ls.generationInFlight;
        int syncBudget = cfg.syncOnLoadRateLimit() - ls.syncInFlight;
        if (genBudget <= 0 && syncBudget <= 0) return;

        int rd = this.renderDistanceChunks();
        int genLimit = Math.min(cfg.maxGenerationRequestDistance(), rd);
        int syncLimit = cfg.syncOnLoadEnabled() ? Math.min(cfg.maxSyncOnLoadDistance(), rd) : 0;
        int maxRing = Math.min(MAX_SECTION_RADIUS, Math.max(genLimit, syncLimit) / 4 + 2);
        boolean bounded = cfg.generationMaxChunkRadius() > 0;

        int firstUnsettled = -1;
        for (int r = ls.firstIncompleteRing; r <= maxRing; r++) {
            boolean unsettled = false;
            for (int dx = -r; dx <= r; dx++) {
                //Full column on the ring's x edges, only the two ends between them
                int step = Math.abs(dx) == r ? 1 : 2 * r;
                for (int dz = -r; dz <= r; dz += step) {
                    int sx = psx + dx;
                    int sz = psz + dz;
                    long pos = DhSectionPos.pack(DhSectionPos.SECTION_DETAIL, sx, sz);
                    int dist = DhSectionPos.chunkDistance(sx, sz, pcx, pcz);
                    if (dist > Math.max(genLimit, syncLimit)) continue;
                    if (ls.done.contains(pos) || ls.outOfRange.contains(pos)) continue;
                    if (bounded && DhSectionPos.chunkDistance(sx, sz, cfg.generationCenterChunkX(), cfg.generationCenterChunkZ()) > cfg.generationMaxChunkRadius() + 2) continue;
                    if (ls.pendingPos.contains(pos) || ls.retryAt.get(pos) > now) {
                        unsettled = true;
                        continue;
                    }
                    boolean sync = ls.store.has(pos);
                    if (sync && !cfg.syncOnLoadEnabled()) {
                        ls.done.add(pos);
                        continue;
                    }
                    if (dist > (sync ? syncLimit : genLimit)) continue;
                    unsettled = true;
                    if ((sync ? syncBudget : genBudget) <= 0) continue;
                    this.request(ls, pos, sync);
                    if (sync) syncBudget--;
                    else genBudget--;
                    if (genBudget <= 0 && syncBudget <= 0) {
                        ls.firstIncompleteRing = firstUnsettled == -1 ? r : firstUnsettled;
                        return;
                    }
                }
            }
            if (unsettled && firstUnsettled == -1) firstUnsettled = r;
        }
        ls.firstIncompleteRing = firstUnsettled == -1 ? maxRing + 1 : firstUnsettled;
    }

    private void request(LevelState ls, long pos, boolean sync) {
        int tracker = this.nextTracker++;
        if (this.nextTracker < 0) this.nextTracker = 1;
        var p = new Pending(pos, sync);
        ls.pending.put(tracker, p);
        ls.pendingPos.add(pos);
        if (sync) ls.syncInFlight++;
        else ls.generationInFlight++;
        this.send(new DhMessage.FullDataSourceRequest(tracker, ls.levelKey, pos, sync ? ls.store.get(pos) : null));
    }

    // ---- Shutdown ----

    //Stops the session, waits briefly for the in progress write so engine refs are released before voxy shuts down
    void stop() {
        if (this.closed) return;
        this.closed = true;
        this.state = State.CLOSED;
        this.receiver.shutdown();//Queued tasks see the closed flag and return immediately
        try {
            if (!this.receiver.awaitTermination(5, TimeUnit.SECONDS)) {
                Logger.warn("Distant horizons receiver did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        this.dropLevel();
        this.buffers.clear();
    }

    void addDebug(List<String> out) {
        var ls = this.level;
        out.add("DH: " + this.state + " " + (ls == null || ls.levelKey == null ? "-" : ls.levelKey));
        if (ls != null) {
            out.add("DH in-flight/done/queued: " + ls.pending.size() + "/" + ls.done.size() + "/" + this.queuedWrites);
        }
        out.add("DH received: " + this.sectionsReceived + " sections, " + (this.bytesReceived >> 10) + " KiB");
    }
}
