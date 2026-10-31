// Mirror sky (ROUND2 sky, 2026-10-26). Replaces Skybox/Cubemap at runtime (a material instance; the world's DF_GaiaSky
// material and its Gaia HDR are only read) and keeps its look by default: same cubemap, _Tint, _Exposure, _Rotation.
// On top, all driven by MirrorSky.cs from the client's header:
//  - the baked sun of the Gaia HDR is painted out, a sun disc + glare is drawn where the directional light really is;
//  - a drifting procedural cloud layer (tileable noise texture made at runtime) whose coverage / darkness follow
//    cloudCover / rain / storm, lit by the sun / moon colour, flashed by lightning;
//  - night: a dark gradient, procedural stars turning with the sun's orbit (faded by twilight, cloud and horizon), and the
//    red + blue moons with phases lit from the real sun direction.
// Cost: one cubemap sample (three around the baked sun only), two noise samples, a few dot products per sky pixel.
Shader "DFMirror/Sky"
{
    Properties
    {
        [NoScaleOffset] _Tex ("Cubemap (HDR)", Cube) = "grey" {}
        _Tint ("Tint Color", Color) = (0.5, 0.5, 0.5, 0.5)
        _Exposure ("Exposure", Range(0, 8)) = 1.0
        _Rotation ("Rotation", Range(0, 360)) = 0
        [NoScaleOffset] _NoiseTex ("Cloud noise (tileable)", 2D) = "grey" {}
        [NoScaleOffset] _MoonTexA ("Moon A (red)", 2D) = "grey" {}
        [NoScaleOffset] _MoonTexB ("Moon B (blue)", 2D) = "grey" {}
        [NoScaleOffset] _MoonTexC ("Moon C (ghost)", 2D) = "grey" {}
    }
    SubShader
    {
        Tags { "Queue" = "Background" "RenderType" = "Background" "PreviewType" = "Skybox" "RenderPipeline" = "UniversalPipeline" }
        Cull Off ZWrite Off
        Pass
        {
            HLSLPROGRAM
            #pragma vertex vert
            #pragma fragment frag

            #include "Packages/com.unity.render-pipelines.universal/ShaderLibrary/Core.hlsl"
            #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/EntityLighting.hlsl"
            #include "Assets/DFMirror/Shaders/Include/DFMSky.hlsl"
            struct Attributes { float4 positionOS : POSITION; };
            struct Varyings { float4 positionCS : SV_POSITION; float3 dir : TEXCOORD0; };

            Varyings vert(Attributes i)
            {
                Varyings o;
                o.positionCS = TransformObjectToHClip(i.positionOS.xyz);
                o.dir = i.positionOS.xyz;
                return o;
            }

            half4 frag(Varyings i) : SV_Target { return DFMSkyColor(normalize(i.dir)); }
            ENDHLSL
        }
    }
    // ---- HDRP 17 (2026-10-28 HDRP player port): the same sky as an HDRP sky (DFMirrorHdSky / DFMirrorHdSkyRenderer, Runtime/Hdrp):
    // full-screen passes, pass 0 = sky cubemap baking (ambient probe + reflections), pass 1 = the camera's sky (exposed).
    // _SkyIntensity (nits per unit of the URP look) is set by MirrorEnvironment through the volume's sky multiplier.
    SubShader
    {
        PackageRequirements { "com.unity.render-pipelines.high-definition" }
        Tags { "RenderPipeline" = "HDRenderPipeline" }
        Pass
        {
            ZWrite Off ZTest Always Blend Off Cull Off
            HLSLPROGRAM
        #pragma vertex VertSky
        #pragma target 4.5
        #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Common.hlsl"
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Color.hlsl"
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/CommonLighting.hlsl"
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/EntityLighting.hlsl"
        #include "Packages/com.unity.render-pipelines.high-definition/Runtime/ShaderLibrary/ShaderVariables.hlsl"
        #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Sky/SkyUtils.hlsl"
        #include "Assets/DFMirror/Shaders/Include/DFMSky.hlsl"
        float _SkyIntensity;
        struct AttributesSky { uint vertexID : SV_VertexID; UNITY_VERTEX_INPUT_INSTANCE_ID };
        struct VaryingsSky { float4 positionCS : SV_POSITION; UNITY_VERTEX_OUTPUT_STEREO };
        VaryingsSky VertSky(AttributesSky input)
        {
            VaryingsSky o; UNITY_SETUP_INSTANCE_ID(input); UNITY_INITIALIZE_VERTEX_OUTPUT_STEREO(o);
            o.positionCS = GetFullScreenTriangleVertexPosition(input.vertexID, UNITY_RAW_FAR_CLIP_VALUE);
            return o;
        }
        // HDRP's view direction points from the sky towards the camera
        float4 SkyHD(VaryingsSky i, float exposure) { return float4(DFMSkyColor(-GetSkyViewDirWS(i.positionCS.xy)).rgb * _SkyIntensity * exposure, 1); }
        float4 FragBaking(VaryingsSky i) : SV_Target { return SkyHD(i, 1.0); }
        float4 FragRender(VaryingsSky i) : SV_Target { UNITY_SETUP_STEREO_EYE_INDEX_POST_VERTEX(i); return SkyHD(i, GetCurrentExposureMultiplier()); }
            #pragma fragment FragBaking
            ENDHLSL
        }
        Pass
        {
            ZWrite Off ZTest LEqual Blend Off Cull Off
            HLSLPROGRAM
        #pragma vertex VertSky
        #pragma target 4.5
        #pragma only_renderers d3d11 playstation xboxone xboxseries vulkan metal switch
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Common.hlsl"
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/Color.hlsl"
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/CommonLighting.hlsl"
        #include "Packages/com.unity.render-pipelines.core/ShaderLibrary/EntityLighting.hlsl"
        #include "Packages/com.unity.render-pipelines.high-definition/Runtime/ShaderLibrary/ShaderVariables.hlsl"
        #include "Packages/com.unity.render-pipelines.high-definition/Runtime/Sky/SkyUtils.hlsl"
        #include "Assets/DFMirror/Shaders/Include/DFMSky.hlsl"
        float _SkyIntensity;
        struct AttributesSky { uint vertexID : SV_VertexID; UNITY_VERTEX_INPUT_INSTANCE_ID };
        struct VaryingsSky { float4 positionCS : SV_POSITION; UNITY_VERTEX_OUTPUT_STEREO };
        VaryingsSky VertSky(AttributesSky input)
        {
            VaryingsSky o; UNITY_SETUP_INSTANCE_ID(input); UNITY_INITIALIZE_VERTEX_OUTPUT_STEREO(o);
            o.positionCS = GetFullScreenTriangleVertexPosition(input.vertexID, UNITY_RAW_FAR_CLIP_VALUE);
            return o;
        }
        // HDRP's view direction points from the sky towards the camera
        float4 SkyHD(VaryingsSky i, float exposure) { return float4(DFMSkyColor(-GetSkyViewDirWS(i.positionCS.xy)).rgb * _SkyIntensity * exposure, 1); }
        float4 FragBaking(VaryingsSky i) : SV_Target { return SkyHD(i, 1.0); }
        float4 FragRender(VaryingsSky i) : SV_Target { UNITY_SETUP_STEREO_EYE_INDEX_POST_VERTEX(i); return SkyHD(i, GetCurrentExposureMultiplier()); }
            #pragma fragment FragRender
            ENDHLSL
        }
    }
    Fallback Off
}
