package me.cortex.voxy.client.iris;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import me.cortex.voxy.client.core.gl.GlTexture;

import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL30C.GL_DEPTH24_STENCIL8;
import static org.lwjgl.opengl.GL30C.GL_DEPTH32F_STENCIL8;
import static org.lwjgl.opengl.GL30C.GL_DEPTH_COMPONENT32F;
import static org.lwjgl.opengl.GL43C.glCopyImageSubData;

/**
 * Iris 1.12 only accepts RenderPearl textures as shader pack samplers, while voxy renders into raw GL textures.
 * This keeps a RenderPearl copy of a voxy depth texture so it can be exposed to the shader pack (vxDepthTex*).
 */
public final class VoxyDepthMirror {
    private final String name;
    private GpuTexture texture;
    private GpuTextureView view;

    public VoxyDepthMirror(String name) {
        this.name = name;
    }

    public void copyFrom(GlTexture source) {
        if (source == null) {
            return;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        if (this.texture == null || this.texture.getWidth(0) != width || this.texture.getHeight(0) != height) {
            this.free();
            var device = RenderSystem.getDevice();
            this.texture = device.createTexture(this.name, GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, toGpuFormat(source.getFormat()), width, height, 1, 1);
            this.view = device.createTextureView(this.texture);
        }
        int dst = ((com.mojang.renderpearl.backend.opengl.GlTexture) this.texture).glId();
        glCopyImageSubData(source.id, GL_TEXTURE_2D, 0, 0, 0, 0, dst, GL_TEXTURE_2D, 0, 0, 0, 0, width, height, 1);
    }

    /** @return the mirrored depth, or null if nothing has been rendered yet */
    public GpuTextureView getView() {
        return this.view;
    }

    public void free() {
        if (this.view != null) {
            this.view.close();
            this.view = null;
        }
        if (this.texture != null) {
            this.texture.close();
            this.texture = null;
        }
    }

    private static GpuFormat toGpuFormat(int glFormat) {
        return switch (glFormat) {
            case GL_DEPTH24_STENCIL8 -> GpuFormat.D24_UNORM_S8_UINT;
            case GL_DEPTH32F_STENCIL8 -> GpuFormat.D32_FLOAT_S8_UINT;
            case GL_DEPTH_COMPONENT32F -> GpuFormat.D32_FLOAT;
            default -> throw new IllegalStateException("Unsupported voxy depth format for iris mirroring: " + glFormat);
        };
    }
}
