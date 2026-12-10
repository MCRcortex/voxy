package me.cortex.voxy.client.core.gl;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.opengl.GlDevice;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;

public final class VanillaGlState {
    // GlStateManager is per-device since 26.4; voxy only supports the OpenGL backend
    public static GlStateManager get() {
        return ((GlDevice) ((FrontendGpuDevice) RenderSystem.getDevice()).backend).stateManager();
    }
}
