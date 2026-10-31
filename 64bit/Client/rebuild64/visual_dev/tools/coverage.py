"""Refresh request/field coverage from the read-only spec and generated proxy declarations."""
from pathlib import Path
import re
own=Path(__file__).resolve().parents[1];base=own.parent
spec=(base/'specs/requests/03_animation_actor_visual.md').read_text(encoding='utf-8');generated=(base/'out/generated/proxy_structs.gen.hpp').read_text(encoding='utf-8')
implemented={0x61:'0xc4 clip names/types/durations/count; type recovered at SFAS +144.',0x63:'Ten-sample lagged fixed-point movement timer; track/set/global routing and lifecycle.',0x78:'0xc3 reference frame names; original ignores IncludeEmptyNames and subset.',0x168:'0x167 named set frame names; ERROR/-5 missing set.',0x1d4:'Four original eye modes, stochastic state machine, rest quaternions, relation/object writes and lifecycle.',0xa3:'Name/local-ID shader selection, subset/material shader toggles; original ork face shader + damage texture.',0xa7:'All six local/global colour and power changes; distinct REPGlobalMaterial and REPMaterial semantics.',0x52f:'Exact silent no-op wrapper.',0x6ed:'Explicit editor reload no-op, allowed by spec.'}
partial={0x7b:'Typed 0xcc position/rotation implemented for active engine objects; retired lookup unavailable through host.',0x7c:'Uniform visual scale, whole visibility and part visibility; collision scale/spatial reinsertion not mirrored.',0xa4:'Material main-texture replacement implemented; general texture ID/stage layout still needs oracle comparison.',0xa5:'Flag stored; shared renderer has no shadow-casting pass.',0xa6:'Typed 0xd7; names/IDs/count and material texture stage query; multi-part root shader layout needs comparison.',0x28f:'Compatible skeleton mesh swaps; whole-mesh controller rebuild differs from original.',0x165:'Fixed-time rotational override implemented post-mix; original per-priority placement remains different.',0x8f:'Bone transforms, collision flag, live controller detach/restore and engine/physics pose publishing implemented; see integration limits.',0x90:'Object relation update/remove flags/transforms/receipts implemented; retired and scene-order limits.',0x14c:'Generic object relation lifecycle/flags/offsets implemented; original does not detach physics on this path.',0x3b2:'Rigid/collider object attachments with controller preservation implemented; late controller edits / collision reinsertion parity unverified.',0x583:'Typed 0x584 failure response implemented; parking solver missing.',0x638:'Typed 0x639 failure response implemented; ground solver missing.',0x6bb:'Typed 0x6bc failure response implemented; road generator missing.',0x6e1:'Typed 0x6e2 failure response implemented; original authored bounds query missing.',0x6f3:'Typed 0x6f4 failure response implemented; audio occlusion solver missing.',0x62:'Existing middleware setup; original time advancement differs.',0x64:'Existing middleware auto-timer handling; other timer operations incomplete.',0x65:'Existing middleware typed 0xc5 and priority blend; other keyed events incomplete.',0x66:'Existing middleware tracks; set-index/relative-normalised fields incomplete.',0x5a:'Existing light router produces failure receipts; light creation missing.',0x5c:'Existing light router produces failure receipts; light modify missing.',0x5e:'Existing light router produces failure receipts; spherical rendering missing.',0x169:'Existing light router produces failure receipts; splatter rendering missing.',0x2ae:'Existing light router produces failure receipts; volumetric rendering missing.'}
excluded={0x83,0x84,0x85,0x129,0x27b,0x127,0x1f9,0x233,0x24d,0x385}
rows=[]
for line in spec.splitlines():
 if not line.startswith('### 0x'):continue
 for hexid in re.findall(r'0x([0-9a-f]+)',line):
  id=int(hexid,16)
  if any(r[0]==id for r in rows):continue
  if id in implemented:status='implemented';note=implemented[id]
  elif id in partial:status='partial';note=partial[id]
  elif id in excluded:status='out of scope';note='Particles/trails, render-box rain/snow or procedural hit / external-bone reactions.'
  else:status='missing';note='Not intercepted by this package. Original behaviour not claimed; see spec and existing owner.'
  rows.append((id,line[4:].replace('|','/'),status,note))
fields=[]
for id,_,status,note in rows:
 match=re.search(r'struct P'+str(id)+r'_\w+ \{.*?\n\s*};',generated,re.S)
 if not match:raise RuntimeError(f'Generated declaration absent: {id:x}')
 for line in match[0].splitlines():
  if line.lstrip().startswith("static "):continue
  field=re.match(r'\s+(?!static)(.+?)\s+(\w+)(?=[={])',line)
  if not field:continue
  name=field[2];fs=status;detail='Same request status; '+note
  if id in {0x583,0x638,0x6bb,0x6e1,0x6f3}:
   fs='partial' if name in {'bT','ada','GUID','awP','jse'} else 'missing'
   detail='Failure reply uses routing/correlation only; solver does not consume this operation field.'
  elif id==0x1d4 and name in {'lh','etU'}:detail='lh ignored by original; create relation mode comes from mask 0x10, later etU replaces it.'
  elif id==0x1d4 and name=='etT':detail='All create/remove/modify/mode/trigger bits; 4/8 store +8, which original scene/eye tick does not read.'
  elif id==0x8f and name in {'V','RelationGUID'}:fs='implemented';detail='Original client GUID callback copies supplied seed; no new numeric GUID policy invented.'
  elif id==0x8f and name=='ll':fs='implemented';detail='Suppress collision only when requested; restore saved original flag on detach.'
  elif id==0xa7:detail='Global bits 1/2/4; local bits 8/16/32. RGBA and finite power bound independently of shader selection.'
  elif id==0x63 and name=='dt':detail='Timer seed/lookup GUID; generated proxy optionality is retained, not rewritten outside visual_dev.'
  elif id==0x28f and name=='hhU':detail='Handler 01321910 does not read this field; accepted/ignored as original.'
  elif id in {0x61,0x78,0x168} and name=='lh':detail='Ignored by original metadata handlers.'
  elif id==0x78 and name=='hWg':detail='Ignored by original 01322cf0 / 0135c290; names including empty ones retained.'
  elif id==0xa6 and name=='aen':detail='Queries object-owned texture stage; never returns a shader-fixed damage map as a mesh texture.'
  elif id==0x3b2 and name=='fWp':detail='Original create stores follower collision byte; request field is not read on recovered path. Preserve collision.'
  elif id==0x7c and name=='Scale':fs='partial';detail='Uniform rendering scale only; original collision scaling callback / spatial reinsertion still missing.'
  fields.append((id,name,fs,detail))
text=(own/'IMPL.md').read_text(encoding='utf-8')
text=text.split('<!-- GENERATED COVERAGE -->')[0]
text+='<!-- GENERATED COVERAGE -->\n\n## Request coverage\n\nStatus refers to code coverage, not runtime verification. All new code is compile-only. Existing middleware behaviour is explicitly distinguished. Every one of the 71 spec headings/IDs is listed. Out-of-scope requests remain listed.\n\n| ID | Request | Status | Evidence / limitation |\n| --- | --- | --- | --- |\n'
text+='\n'.join(f'| `0x{i:x}` | {n} | {s} | {d} |' for i,n,s,d in rows)
text+='\n\n## Field coverage\n\nEvery declared field for those requests is enumerated below, including inherited routing/correlation fields and fields ignored by the original handler. Generated declarations are a field-name inventory, not proof of original semantics. Names and operation masks are cross-referenced in the evidence notes above. Missing-operation replies are marked partial transport and missing operation fields, never implemented solvers.\n\n| Request | Field | Status | Detail |\n| --- | --- | --- | --- |\n'
text+='\n'.join(f'| `0x{i:x}` | `{n}` | {s} | {d} |' for i,n,s,d in fields)
(own/'IMPL.md').write_text(text+'\n',encoding='utf-8');print(f'Coverage refreshed: {len(rows)} requests, {len(fields)} fields.')
