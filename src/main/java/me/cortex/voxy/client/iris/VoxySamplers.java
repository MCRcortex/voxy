package me.cortex.voxy.client.iris;

import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;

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

            var opaque = new IrisGlInterop.GlTextureImage(() -> {
                var pipeData = ((IGetIrisVoxyPipelineData)pipeline).voxy$getPipelineData();
                if (pipeData == null || pipeData.thePipeline == null) {
                    return 0;
                }
                //In theory the first frame could be null
                var dt = pipeData.thePipeline.fb.getDepthTex();
                return dt == null ? 0 : dt.id;
            });
            var translucent = new IrisGlInterop.GlTextureImage(() -> {
                var pipeData = ((IGetIrisVoxyPipelineData)pipeline).voxy$getPipelineData();
                if (pipeData == null || pipeData.thePipeline == null) {
                    return 0;
                }
                //In theory the first frame could be null
                var dt = pipeData.thePipeline.fbTranslucent.getDepthTex();
                return dt == null ? 0 : dt.id;
            });

            samplers.addTextureSampler(new SamplerHolder.TextureBinding("voxy/depthTexOpaque", null, () -> GlSampler.MIPPED_NEAREST_NEAREST, null, () -> opaque), false, opaqueNames);
            samplers.addTextureSampler(new SamplerHolder.TextureBinding("voxy/depthTexTrans", null, () -> GlSampler.MIPPED_NEAREST_NEAREST, null, () -> translucent), false, translucentNames);
        }
    }
}
