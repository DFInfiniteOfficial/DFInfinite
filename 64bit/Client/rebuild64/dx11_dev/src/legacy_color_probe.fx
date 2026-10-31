float4 ProbeLeft : REPProbeLeft;
float4 ProbeRight : REPProbeRight;
float4 ProbeViewport : REPProbeViewport;
struct Input {float4 position:POSITION;};
struct Output {float4 position:POSITION;float4 diffuse:COLOR0;float4 light:COLOR1;};
Output VS(Input input){Output output;output.position=input.position;output.position.xy+=input.position.w*ProbeViewport.xy;output.diffuse=1;output.light=lerp(ProbeLeft,ProbeRight,(input.position.x+1)*.5);return output;}
float4 ColorRange(Output input):COLOR{return float4(input.light.xyz*.25+.5,1);}
float4 DotRange(Output input):COLOR{float3 pixel=float3(.3,.5,.7);float3 n=(pixel-.5)*2;n.y=pixel.y*2;float d=dot(input.light.xyz,n);return float4(d*.125+.5,d*.125+.5,d*.125+.5,1);}
float4 ReflectColor(Output input):COLOR{float4 pixel=float4(.3,.5,.7,1);float3 n=(pixel.xyz-.5)*2;n.y=pixel.y*2;float d=dot(input.light.xyz,n);float4 result=pixel;result.xyz+=result.xyz*d*.4;result.a=1;return result;}
technique T0{pass P0{ZEnable=false;ZWriteEnable=false;CullMode=NONE;AlphaTestEnable=false;AlphaBlendEnable=false;FogEnable=false;VertexShader=compile vs_1_1 VS();PixelShader=compile ps_1_1 ColorRange();}}
technique T1{pass P0{ZEnable=false;ZWriteEnable=false;CullMode=NONE;AlphaTestEnable=false;AlphaBlendEnable=false;FogEnable=false;VertexShader=compile vs_1_1 VS();PixelShader=compile ps_1_1 DotRange();}}
technique T2{pass P0{ZEnable=false;ZWriteEnable=false;CullMode=NONE;AlphaTestEnable=false;AlphaBlendEnable=false;FogEnable=false;VertexShader=compile vs_1_1 VS();PixelShader=compile ps_1_1 ReflectColor();}}
