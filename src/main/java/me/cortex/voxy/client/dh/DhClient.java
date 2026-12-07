package me.cortex.voxy.client.dh;

import me.cortex.voxy.client.VoxyClientInstance;
import me.cortex.voxy.client.config.VoxyConfig;
import me.cortex.voxy.common.Logger;
import me.cortex.voxy.commonImpl.VoxyCommon;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ServerboundPlayChannelEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

//Entry point of the distant horizons protocol client, drives the session from fabric events
public final class DhClient {
    private static DhClientSession session;
    private static boolean blocked;//The server closed the session or speaks another version, until reconnect
    private static boolean registered;
    private static int idleTicks;
    private static final Set<String> WARNED = new HashSet<>();

    private DhClient() {}

    public static void init() {
        //The real distant horizons mod owns the channel if it is installed
        if (FabricLoader.getInstance().isModLoaded("distanthorizons")) return;
        try {
            PayloadTypeRegistry.clientboundPlay().register(DhPayload.TYPE, DhPayload.CODEC);
            PayloadTypeRegistry.serverboundPlay().register(DhPayload.TYPE, DhPayload.CODEC);
        } catch (RuntimeException e) {
            Logger.warn("Could not register the distant horizons channel, server LODs are unavailable", e);
            return;
        }
        registered = true;
        //Handlers may run off the client thread depending on the networking version, session state is client thread only
        ClientPlayNetworking.registerGlobalReceiver(DhPayload.TYPE, (payload, ctx) -> onClientThread(ctx.client(), () -> {
            var s = session;
            if (s != null) s.onPayload(payload.data());
        }));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> onClientThread(client, () -> tryStart(client)));
        ServerboundPlayChannelEvents.REGISTER.register((handler, sender, client, channels) -> {
            if (channels.contains(DhPayload.TYPE.id())) onClientThread(client, () -> tryStart(client));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onClientThread(client, DhClient::onDisconnect));
        ClientTickEvents.END_CLIENT_TICK.register(DhClient::tick);
    }

    //Runs immediately on the client thread (the disconnect event must complete before voxy shuts down), otherwise queues
    private static void onClientThread(Minecraft mc, Runnable r) {
        if (mc.isSameThread()) r.run();
        else mc.execute(r);
    }

    private static void tryStart(Minecraft mc) {
        if (!registered || session != null || blocked) return;
        try {
            if (!VoxyConfig.CONFIG.serverLodEnabled || !VoxyCommon.isAvailable()) return;
            if (!(VoxyCommon.getInstance() instanceof VoxyClientInstance instance)) return;
            if (mc.getSingleplayerServer() != null || mc.getConnection() == null || mc.level == null) return;
            if (!ClientPlayNetworking.canSend(DhPayload.TYPE)) return;
            session = new DhClientSession(mc, instance);
            session.start();
        } catch (RuntimeException e) {
            Logger.warn("Failed to start the distant horizons session", e);
            stopSession();
        }
    }

    private static void tick(Minecraft mc) {
        var s = session;
        if (s == null) {
            //Retry now and then, voxy may have been enabled or the server announced the channel late
            if (!blocked && mc.level != null && ++idleTicks % 20 == 0) tryStart(mc);
            return;
        }
        try {
            s.tick();
        } catch (RuntimeException e) {
            Logger.warn("Distant horizons session failed", e);
            s.stop();
        }
        if (s.isClosed()) {
            if (s.isTerminal()) blocked = true;
            session = null;
        }
    }

    //Runs before voxy shuts its instance down (fabric fires this from within Minecraft.disconnect, voxy shuts down at its tail)
    private static void onDisconnect() {
        stopSession();
        blocked = false;
    }

    private static void stopSession() {
        var s = session;
        session = null;
        if (s != null) {
            try {
                s.stop();
            } catch (RuntimeException e) {
                Logger.warn("Failed to stop the distant horizons session", e);
            }
        }
    }

    static void warnOnce(String message) {
        synchronized (WARNED) {
            if (!WARNED.add(message)) return;
        }
        Logger.warn(message);
    }

    public static void addDebug(List<String> lines) {
        var s = session;
        if (s != null) s.addDebug(lines);
    }
}
