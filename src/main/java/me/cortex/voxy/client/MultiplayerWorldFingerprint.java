package me.cortex.voxy.client;

import me.cortex.voxy.client.config.VoxyConfig;
import me.cortex.voxy.client.core.IVoxyRenderSystemHolder;
import me.cortex.voxy.common.Logger;
import me.cortex.voxy.commonImpl.IWorldGetIdentifier;
import me.cortex.voxy.commonImpl.VoxyCommon;
import me.cortex.voxy.commonImpl.WorldIdentifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.storage.LevelData;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Stable world identity on multiplayer servers.
 *
 * <p>Voxy keys a world's storage by the hashed seed the server sends. Behind BungeeCord/Velocity, and on servers
 * with anti seed-cracking plugins, that value is unreliable: it can change on every join (a new, empty storage
 * folder each time, with LODs downloaded again) or be shared by different backend worlds (two worlds writing
 * into one storage, see MCRcortex/voxy#505).
 *
 * <p>Instead, a multiplayer world is identified by a fingerprint of what the server tells the client about it:
 * dimension, dimension type, world spawn and world border. The client receives these before any chunk, on
 * every join and every server/dimension switch. Until both have arrived the level has no identifier, so
 * nothing is ingested or rendered into a wrong world.
 *
 * <p>Compatibility: if storage for the seed-based identifier already exists, it keeps being used. If the server
 * never sends a spawn or border, the seed-based identifier is used after {@link #TIMEOUT_MS}.
 * Singleplayer is unaffected. Can be disabled with {@code multiplayerWorldFingerprint} in the config.
 */
public final class MultiplayerWorldFingerprint {
    private MultiplayerWorldFingerprint() {}

    private static final long TIMEOUT_MS = 10_000;
    private static final String VERSION_TAG = "voxy-world-fingerprint-v1";

    private static final class Pending {
        final WeakReference<ClientLevel> level;
        final WorldIdentifier seedIdentifier;
        final long createdAt = System.currentTimeMillis();
        LevelData.RespawnData spawn;
        boolean hasBorder;
        double borderCenterX, borderCenterZ, borderSize;

        Pending(ClientLevel level, WorldIdentifier seedIdentifier) {
            this.level = new WeakReference<>(level);
            this.seedIdentifier = seedIdentifier;
        }
    }

    /** The level being fingerprinted (only the client's current level ever is). Render thread only. */
    private static Pending PENDING;

    /** A ClientLevel was constructed: hold its identifier back until the fingerprint is known. */
    public static void onLevelCreated(ClientLevel level) {
        PENDING = null;
        if (!VoxyConfig.CONFIG.multiplayerWorldFingerprint) return;
        if (Minecraft.getInstance().getSingleplayerServer() != null) return;//singleplayer: storage is per save
        var seedIdentifier = WorldIdentifier.of(level);
        if (seedIdentifier == null) return;
        ((IWorldGetIdentifier) level).voxy$setIdentifier(null);
        PENDING = new Pending(level, seedIdentifier);
    }

    public static void onSpawn(ClientLevel level, LevelData.RespawnData spawn) {
        var p = pendingFor(level);
        if (p == null) return;
        if (p.spawn == null) p.spawn = spawn;
        tryResolve(p);
    }

    public static void onBorder(ClientLevel level, double centerX, double centerZ, double size) {
        var p = pendingFor(level);
        if (p == null) return;
        if (!p.hasBorder) {
            p.hasBorder = true;
            p.borderCenterX = centerX;
            p.borderCenterZ = centerZ;
            p.borderSize = size;
        }
        tryResolve(p);
    }

    /** Client tick: fall back to the seed-based identifier if the server never sent what the fingerprint needs. */
    public static void tick() {
        var p = PENDING;
        if (p == null) return;
        if (p.level.get() == null) {
            PENDING = null;
            return;
        }
        if (System.currentTimeMillis() - p.createdAt > TIMEOUT_MS) {
            Logger.warn("No world spawn/border received within " + TIMEOUT_MS + "ms, identifying world by its seed instead");
            apply(p, p.seedIdentifier);
        }
    }

    private static Pending pendingFor(ClientLevel level) {
        var p = PENDING;
        return p != null && p.level.get() == level ? p : null;
    }

    private static void tryResolve(Pending p) {
        if (p.spawn == null || !p.hasBorder) return;
        if (seedStorageExists(p.seedIdentifier)) {
            //Keep using data saved before fingerprints existed
            apply(p, p.seedIdentifier);
            return;
        }
        var level = p.level.get();
        if (level == null) {
            PENDING = null;
            return;
        }
        var fingerprinted = new WorldIdentifier(p.seedIdentifier.key, fingerprint(p), p.seedIdentifier.dimension);
        Logger.info("Identified world " + p.seedIdentifier.key.identifier() + " by fingerprint (spawn " + p.spawn.pos().toShortString()
                + " in " + p.spawn.dimension().identifier() + ", border " + p.borderSize + " at " + p.borderCenterX + "," + p.borderCenterZ + ")");
        apply(p, fingerprinted);
    }

    /**
     * Stored in the identifier's seed slot, so the storage folder name and identifier equality follow from it.
     * The dimension type is part of it, so worlds with equal keys but different types no longer collide.
     */
    private static long fingerprint(Pending p) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            update(digest, VERSION_TAG);
            update(digest, p.seedIdentifier.key.identifier().toString());
            update(digest, p.seedIdentifier.dimension.identifier().toString());
            update(digest, p.spawn.dimension().identifier().toString());
            var pos = p.spawn.pos();
            digest.update(ByteBuffer.allocate(3 * 4 + 3 * 8)
                    .putInt(pos.getX()).putInt(pos.getY()).putInt(pos.getZ())
                    .putDouble(p.borderCenterX).putDouble(p.borderCenterZ).putDouble(p.borderSize)
                    .array());
            return ByteBuffer.wrap(digest.digest()).getLong();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }

    private static void update(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
    }

    private static boolean seedStorageExists(WorldIdentifier seedIdentifier) {
        if (!(VoxyCommon.getInstance() instanceof VoxyClientInstance instance)) return false;
        return Files.isDirectory(instance.getStorageBasePath().resolve(seedIdentifier.getWorldId()));
    }

    /** Give the level its identifier and start Voxy on it, as joining the world would have. */
    private static void apply(Pending p, WorldIdentifier identifier) {
        PENDING = null;
        var level = p.level.get();
        if (level == null) return;
        ((IWorldGetIdentifier) level).voxy$setIdentifier(identifier);
        if (Minecraft.getInstance().level != level) return;
        var holder = IVoxyRenderSystemHolder.getNullableHolder();
        if (holder == null) return;
        holder.voxy$setWorld(level);
        if (holder.voxy$getRenderSystem() == null) {
            holder.voxy$createRenderer();
        }
    }
}
