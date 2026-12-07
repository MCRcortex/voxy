package me.cortex.voxy.client.dh;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import me.cortex.voxy.common.Logger;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

//Persistent section position -> server timestamp (ms) of the data last written to voxy, used for sync on load requests.
// Client thread only
final class DhSyncStore {
    private static final int MAGIC = 0x44485359;
    private static final int VERSION = 1;

    private final Path file;
    private final Long2LongOpenHashMap timestamps = new Long2LongOpenHashMap();
    private boolean dirty;

    private DhSyncStore(Path file) {
        this.file = file;
        this.timestamps.defaultReturnValue(Long.MIN_VALUE);
    }

    static DhSyncStore load(Path worldDir, String levelKey) {
        var store = new DhSyncStore(worldDir.resolve("dh_sync_" + sanitize(levelKey) + ".bin"));
        if (Files.isRegularFile(store.file)) {
            try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(store.file)))) {
                if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IOException("bad header");
                int count = in.readInt();
                if (count < 0 || count > (Files.size(store.file) - 12) / 16) throw new IOException("bad count " + count);
                for (int i = 0; i < count; i++) {
                    long pos = in.readLong();
                    store.timestamps.put(pos, in.readLong());
                }
            } catch (IOException | RuntimeException e) {
                Logger.warn("Corrupt distant horizons sync file, starting empty", store.file, e);
                store.timestamps.clear();
            }
        }
        return store;
    }

    static String sanitize(String key) {
        String s = key.replaceAll("[^A-Za-z0-9._-]", "_");
        if (s.length() > 100) s = s.substring(0, 100);
        //Disambiguate keys that were altered
        return s.equals(key) ? s : s + "_" + Integer.toHexString(key.hashCode());
    }

    boolean has(long pos) {
        return this.timestamps.containsKey(pos);
    }

    long get(long pos) {
        return this.timestamps.get(pos);
    }

    void put(long pos, long timestamp) {
        if (this.timestamps.put(pos, timestamp) != timestamp) this.dirty = true;
    }

    int size() {
        return this.timestamps.size();
    }

    boolean isDirty() {
        return this.dirty;
    }

    void saveIfDirty() {
        if (!this.dirty) return;
        var tmp = this.file.resolveSibling(this.file.getFileName() + ".tmp");
        try {
            Files.createDirectories(this.file.getParent());
            try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeInt(MAGIC);
                out.writeInt(VERSION);
                out.writeInt(this.timestamps.size());
                for (var e : this.timestamps.long2LongEntrySet()) {
                    out.writeLong(e.getLongKey());
                    out.writeLong(e.getLongValue());
                }
            }
            Files.move(tmp, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            this.dirty = false;
        } catch (IOException e) {
            Logger.warn("Failed to save distant horizons sync file", this.file, e);
        }
    }
}
