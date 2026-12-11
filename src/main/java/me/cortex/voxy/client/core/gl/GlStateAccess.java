package me.cortex.voxy.client.core.gl;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.opengl.GlDevice;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import me.cortex.voxy.client.mixin.minecraft.FrontendGpuDeviceAccessor;

/**
 * Since Minecraft 26.4 the GL state cache is an instance owned by the GL device instead of a static class.
 */
public final class GlStateAccess {
    private GlStateAccess() {}

    public static GlStateManager get() {
        var backend = ((FrontendGpuDeviceAccessor) RenderSystem.getDevice()).voxy$getBackend();
        return ((GlDevice) backend).stateManager();
    }
}
