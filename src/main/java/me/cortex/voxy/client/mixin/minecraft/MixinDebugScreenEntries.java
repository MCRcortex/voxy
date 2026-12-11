package me.cortex.voxy.client.mixin.minecraft;

import me.cortex.voxy.client.DebugEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.core.WritableRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugScreenEntries.class)
public class MixinDebugScreenEntries {
    //Since 26.4 debug screen entries are a client registry, register ours alongside the vanilla ones
    @Inject(method = "bootstrap", at = @At("RETURN"))
    private static void voxy$registerEntries(WritableRegistry<DebugScreenEntry> registry, CallbackInfo ci) {
        DebugEntries.register(registry);
    }
}
