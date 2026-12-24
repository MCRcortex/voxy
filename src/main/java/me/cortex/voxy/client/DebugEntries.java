package me.cortex.voxy.client;

import me.cortex.voxy.client.core.IVoxyRenderSystemHolder;
import me.cortex.voxy.client.core.util.GPUTiming;
import me.cortex.voxy.commonImpl.VoxyCommon;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.gui.components.debug.DebugGroup;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.core.Registry;
import net.minecraft.core.WritableRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class DebugEntries {
    private static ResourceKey<DebugScreenEntry> key(final String name) {
        return ResourceKey.create(ClientRegistries.DEBUG_SCREEN_ENTRY, Identifier.fromNamespaceAndPath("voxy",name));
    }
    public static final ResourceKey<DebugScreenEntry> GPU_DEBUG = key("gpu_debug");
    public static final ResourceKey<DebugScreenEntry> VERSION = key("version");

    private static final DebugGroup VOXY_MAIN_GROUP = DebugGroup.Builder.titled("Voxy").build();
    public static void init(WritableRegistry<DebugScreenEntry> registry) {
        Registry.register(registry, VERSION, new DebugScreenEntry() {
            @Override
            public void display(final DebugScreenDisplayer displayer, final @Nullable Level level, final @Nullable LevelChunk clientChunk, final @Nullable LevelChunk serverChunk) {
                if (!VoxyCommon.isAvailable()) {
                    displayer.addPriorityLine(ChatFormatting.RED + "voxy-"+VoxyCommon.MOD_VERSION);//Voxy installed, not avalible
                    return;
                }
                var instance = VoxyCommon.getInstance();
                if (instance == null) {
                    displayer.addPriorityLine(ChatFormatting.YELLOW + "voxy-" + VoxyCommon.MOD_VERSION);//Voxy avalible, no instance active
                    return;
                }
                //Voxy instance active
                displayer.addPriorityLine((IVoxyRenderSystemHolder.getNullable()==null?ChatFormatting.DARK_GREEN:ChatFormatting.GREEN)+"voxy-"+VoxyCommon.MOD_VERSION);
            }
        });

        Registry.register(registry, key("debug"), new VoxyDebugScreenEntry());

        Registry.register(registry, GPU_DEBUG, new DebugScreenEntry() {
            @Override
            public void display(DebugScreenDisplayer debugScreenDisplayer, @Nullable Level level, @Nullable LevelChunk levelChunk, @Nullable LevelChunk levelChunk2) {

            }
        });
    }

    private static boolean previousGpuDebugEnabled = false;
    public static void onRebuild(Map<ResourceKey<DebugScreenEntry>, DebugScreenEntryStatus> allStatuses, List<ResourceKey<DebugScreenEntry>> enabled) {
        var entry = allStatuses.getOrDefault(GPU_DEBUG, DebugScreenEntryStatus.NEVER);
        if ((entry!=DebugScreenEntryStatus.NEVER)!=previousGpuDebugEnabled) {
            previousGpuDebugEnabled ^= true;

            GPUTiming.INSTANCE.setEnabled(previousGpuDebugEnabled);
            RenderStatistics.enabled = previousGpuDebugEnabled;
            var renderer = Minecraft.getInstance().levelExtractor;
            if (renderer!=null)renderer.allChanged();
        }
    }
}
