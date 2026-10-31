#pragma once
// API-neutral authored material description. No Windows or graphics API types.
#include "render_data.hpp"
#include <map>
#include <string>
namespace df64::render {
using EffectAssignments=std::map<std::string,std::string>;
struct EffectProgram {
 bool vertex=false;
 std::string entry,profile,legacyProfile,failure;
 Buffer bytecode;
};
// Stage/register-indexed state (Texture[0], TexCoordIndex[1], AddressU[0], ColorOp[n],
// VertexShaderConstantF[n] ...) kept verbatim. An empty handler means nothing executes it,
// so resolveEffectState(EffectPass) rejects the pass; a non-empty handler names the
// documented narrow lowering that does (e.g. compile_fixed_function.py lower_water).
struct EffectIndexedAssignment {std::string name;uint32_t index=0;std::string value,handler;};
using EffectIndexedAssignments=std::vector<EffectIndexedAssignment>;
// D3DX annotation `type name = value;` (e.g. post-process technique ScaleX/ScaleY).
struct EffectAnnotation {std::string type,name,value;};
using EffectAnnotations=std::vector<EffectAnnotation>;
struct EffectSampler {std::string name;EffectAssignments states;EffectIndexedAssignments indexed;};
struct EffectPass {
 std::string name;
 EffectAnnotations annotations;
 EffectAssignments states;
 EffectIndexedAssignments indexed;
 uint32_t vertex=UINT32_MAX,pixel=UINT32_MAX;
};
struct EffectTechnique {std::string name;EffectAnnotations annotations;std::vector<EffectPass> passes;};
struct EffectData {
 std::string source;
 // uniforms: variable -> RE semantic (incl. initialized declarations); uniformDefaults:
 // variable -> authored initializer text (e.g. "{ 1 , 1 , 1 , 1 }", "NULL").
 EffectAssignments uniforms,uniformDefaults,textures;
 std::vector<EffectSampler> samplers;
 std::vector<EffectProgram> programs;
 std::vector<EffectTechnique> techniques;
 const EffectPass& pass(uint32_t technique,uint32_t index)const;
};
EffectData readEffectData(const Buffer& bytes);
}
