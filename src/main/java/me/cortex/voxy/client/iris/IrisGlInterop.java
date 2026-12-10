package me.cortex.voxy.client.iris;

import com.mojang.renderpearl.backend.opengl.GlTextureView;
import net.irisshaders.iris.backend.IrisImage;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.TextureType;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;

//Resolves Iris 1.12 texture bindings to raw GL ids, mirroring how Iris' own GL backend binds them (GlShaderBindings)
public final class IrisGlInterop {
    //At most 32 distinct descriptions exist, so these are never freed
    private static final Map<GlSampler.Description, GlSampler> SAMPLERS = new ConcurrentHashMap<>();

    public static int textureId(SamplerHolder.TextureBinding binding) {
        if (binding.image() != null) {
            return Math.toIntExact(binding.image().get().getView());
        }
        var view = binding.texture().get();
        return view == null ? 0 : ((GlTextureView) view).glId();
    }

    public static int samplerId(SamplerHolder.TextureBinding binding, boolean comparison) {
        var nativeSampler = binding.nativeSampler() == null ? null : binding.nativeSampler().get();
        if (nativeSampler != null && !comparison) {
            return ((com.mojang.renderpearl.backend.opengl.GlSampler) nativeSampler).getId();
        }
        var d = binding.sampler().get().description();
        var key = new GlSampler.Description(d.linear(), d.linearMips(), d.mipmapped(), comparison, d.clamp());
        return SAMPLERS.computeIfAbsent(key, GlSampler::new).getId();
    }

    //Exposes one of voxy's own GL textures to Iris as an image, the id is resolved every time Iris binds it
    public record GlTextureImage(IntSupplier id) implements IrisImage {
        @Override public TextureType getType() { return TextureType.TEXTURE_2D; }
        @Override public int getWidth() { return 0; }
        @Override public int getHeight() { return 0; }
        @Override public int getDepth() { return 1; }
        @Override public long getView() { return this.id.getAsInt(); }
        @Override public void upload(ByteBuffer pixels) { throw new UnsupportedOperationException(); }
        @Override public void clear() { throw new UnsupportedOperationException(); }
        @Override public void close() { }//Owned by voxy
    }
}
