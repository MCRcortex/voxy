package me.cortex.voxy.client.iris;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.minecraft.client.Minecraft;

import java.util.function.Function;

public class VoxySamplers {
    public static void addSamplers(IrisRenderingPipeline pipeline, SamplerHolder samplers) {
        var patchData = ((IGetVoxyPatchData)pipeline).voxy$getPatchData();
        if (patchData != null) {
            String[] opaqueNames = new String[]{"vxDepthTexOpaque"};
            String[] translucentNames = new String[]{"vxDepthTexTrans"};
            /*
            if (IrisShaderPatch.IMPERSONATE_DISTANT_HORIZONS) {
                opaqueNames = new String[]{"vxDepthTexOpaque", "dhDepthTex1"};
                translucentNames = new String[]{"vxDepthTexTrans", "dhDepthTex", "dhDepthTex0"};
            }*/

            samplers.addTextureSampler(depthBinding(pipeline, "vxDepthTexOpaque", p -> p.opaqueDepthMirror.getView()), false, opaqueNames);
            samplers.addTextureSampler(depthBinding(pipeline, "vxDepthTexTrans", p -> p.translucentDepthMirror.getView()), false, translucentNames);
        }
    }

    private static SamplerHolder.TextureBinding depthBinding(IrisRenderingPipeline pipeline, String key, Function<me.cortex.voxy.client.core.IrisVoxyRenderPipeline, GpuTextureView> getter) {
        return new SamplerHolder.TextureBinding(key, () -> {
            GpuTextureView view = null;
            var pipeData = ((IGetIrisVoxyPipelineData)pipeline).voxy$getPipelineData();
            if (pipeData != null && pipeData.thePipeline != null) {
                view = getter.apply(pipeData.thePipeline);
            }
            //Iris requires a valid texture to be bound, before voxy has rendered anything fall back to the vanilla depth (same as iris does for DH)
            if (view == null || view.isClosed()) {
                view = Minecraft.getInstance().gameRenderer.mainRenderTarget().getDepthTextureView();
            }
            return view;
        }, () -> GlSampler.NEAREST);
    }
}
