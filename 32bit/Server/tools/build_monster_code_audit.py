"""Offline documentation builder. Reads game data/code; writes only Research/Notes/notes/monster_audit."""
from pathlib import Path
import xml.etree.ElementTree as ET
import json, re, hashlib
from collections import defaultdict, Counter

import sys  # noqa: E402
sys.path.insert(0, str(next(p for p in Path(__file__).resolve().parents if (p / "dfi_paths.py").is_file())))
import dfi_paths as dfi  # noqa: E402
BASE = dfi.ROOT   # input paths are recorded relative to the workspace root
DATA = dfi.GAME32 / 'data/dev/dfdata/xml-files'
SRC = dfi.DECOMPILES / 'java_1048debug'
OUT = dfi.NOTES / 'notes/monster_audit'
HOST_SRC = dfi.DFHOST / 'src'
OUT.mkdir(exist_ok=True)
(OUT / 'profiles').mkdir(exist_ok=True)
inputs = {}

def read(p):
    raw = p.read_bytes()
    inputs[str(p.relative_to(BASE)).replace('\\','/')] = hashlib.sha256(raw).hexdigest()
    return raw.decode('utf-8-sig')

def xml(p): return ET.fromstring(read(p))
def val(n,p,default=''):
    x=n.find(p)
    return x.get('Value',default) if x is not None else default
def link(p,label=None): return f'[{label or p.name}]({p.as_posix()})'
def esc(s): return str(s).replace('|','\\|').replace('\n',' ')
def slug(s): return re.sub(r'[^a-z0-9]+','_',s.lower()).strip('_')
def flat(n,prefix=''):
    out=[]
    for c in n:
        path=prefix+c.tag
        if c.attrib: out.append((path,dict(c.attrib)))
        out.extend(flat(c,path+'/'))
    return out

def tree(p):
    result={}
    def visit(n,anc):
        name=val(n,'SFName/SFString')
        if name:
            result[name.lower()]={'name':name,'ancestors':anc,'fields':dict((c.tag,val(n,c.tag+'/*')) for c in n if c.tag!='SFListItem')}
            anc=anc+[name.lower()]
        for c in n.findall('SFListItem'): visit(c,anc)
    visit(xml(p),[])
    return result
resources=tree(DATA/'gamelogicinfo/resourcetree.xml')
skills=tree(DATA/'gamelogicinfo/skilltree.xml')
census=json.loads(read(dfi.NOTES/'notes/monster_skill_census.json'))
errors=[]

placements=defaultdict(list)
for level in xml(DATA/'zones/dynamic_objects_spawnpoints.xml').iter('Level'):
    level_id=val(level,'Guid/SFInteger')
    for n in level.findall('LevelObjectList/SFLevelObjectSpawnPoint'):
        pos=n.find('Position/SFVector3')
        placements[val(n,'DescriptionFilename/SFString').lower()].append({'level_id':level_id,'position':dict(pos.attrib) if pos is not None else {}})
spawns=defaultdict(list)
spawn_count=0
for p in sorted((DATA/'object/spawnpoint').glob('*.xml')):
    try:r=xml(p)
    except ET.ParseError as e:errors.append({'file':str(p),'error':str(e)});continue
    if r.tag!='SFSpawnPoint':continue
    spawn_count+=1
    entries=r.findall('ResourceSpawnList/ResourceSpawn')
    total=sum(int(val(n,'SpawnPointResourceSpawnProbability/SFInteger','0')) for n in entries)
    for n in entries:
        spawns[val(n,'SFResourceName/SFString').lower()].append({'file':str(p.relative_to(BASE)),
          'name':val(r,'SpawnPointName/SFString'),'radius':val(r,'Radius/SFFloat'),
          'weight':val(n,'SpawnPointResourceSpawnProbability/SFInteger'),'weight_total':total,
          'count_min':val(r,'SpawnPointMOBSNumber/SpawnPointMOBSNumberMin/SFInteger'),
          'count_max':val(r,'SpawnPointMOBSNumber/SpawnPointMOBSNumberMax/SFInteger'),
          'respawn_min_minutes':val(r,'RespawnIndividualDelay/SpawnPointRespawnIndividualDelayMin/SFFloat'),
          'respawn_max_minutes':val(r,'RespawnIndividualDelay/SpawnPointRespawnIndividualDelayMax/SFFloat'),
          'navmesh':val(r,'SFNavMesh/SpawnPointNavMeshName/SFString'),'navmesh_type':val(r,'SFNavMesh/SpawnPointNavMeshType/SFString'),
          'placements':placements.get(p.name.lower(),[]),'declared_fields':flat(r)})

consumed={'LevelUpName','Alignment','KillOnSightList','Type','HearingRange','SenseOfSmell','FieldOfView',
          'MeleePrimaryAnimation','RangePrimaryAnimation','SpecialPrimaryAnimation','AffectedByFear','VisionType','ActiveDayPeriods'}
defaults={'Alignment':'0','HearingRange':'30.0','FieldOfView':'180','SenseOfSmell':'false','Type':'NONE',
          'VisionType':'DEFAULT','AffectedByFear':'false','MeleePrimaryAnimation':'false','RangePrimaryAnimation':'false',
          'SpecialPrimaryAnimation':'false','ActiveDayPeriods':'all','LevelUpName':'none'}
profiles=[]
index=['# Monster species profiles','', 'Offline local-data snapshot, 2026-10-29. Raw resource values are not post-equipment runtime values. Spawn listings show declarations and placements, not active population. No live observations.', '',
       '| Monster | Object type / policy | HP | Spell assignments | Placed spawn definitions | Profile |','|---|---|---:|---:|---:|---|']
spell_names=set()
for m in census['mobs']:
    p=Path(m['source']); r=xml(p); key=m['name'].lower(); meta=resources.get(key,{})
    anc=meta.get('ancestors',[])
    policy='cke (grounded)' if 'r_grounded monsters' in anc else 'unresolved'
    if 'r_flying monsters' in anc:policy='kru (flying)'
    if 'r_aquatic monsters' in anc:policy='egj (aquatic)'
    if 'r_water floaters' in anc:policy='agj (water floater)'
    attrs=[]
    for n in r:
        if n.tag.endswith('Attribute'):
            attrs.append({'name':val(n,'SFAttributeName/SFString'),'type':n.tag,
                'value':val(n,'SFValue/*'),'min':val(n,'SFMinValue/*'),'max':val(n,'SFMaxValue/*'),'maxmax':val(n,'SFMaxMaxValue/*')})
    mi=r.find('MonsterInfo'); mi=mi if mi is not None else ET.Element('MonsterInfo')
    unconsumed=sorted(set(n.tag for n in mi)-consumed)
    effective=dict(defaults)
    for n in mi:
        if n.tag in consumed:effective[n.tag]=flat(n)
    inv=Path(m['inventory']) if m['inventory'] else None
    loot=[]
    if inv and inv.exists():
        ir=xml(inv)
        for sec in ['SFLootInventory','SFSkinningInventory']:
            root=ir.find(sec)
            if root is None:continue
            def visit(n,group):
                for i,c in enumerate(n):
                    if c.tag=='SFRandomItem':visit(c,group+f'/random[{i}]')
                    elif c.tag=='SFItem':
                        item=dict(c.attrib);item['group']=group;item['details']=flat(c);loot.append(item)
            visit(root,sec)
    spells=[s for s in m['skills'] if 's_spells' in skills.get(s['name'].lower(),{}).get('ancestors',[])]
    spell_names.update(s['name'].lower() for s in spells)
    record={'name':m['name'],'resource':str(p.relative_to(BASE)),'object_type':m['object_type'],'policy':policy,
       'ancestry':anc,'attributes':attrs,'monster_info_declared':flat(mi),'monster_info_effective':effective,
       'monster_info_not_read_by_keo':unconsumed,'skills':m['skills'],'inventory':str(inv.relative_to(BASE)) if inv else None,
       'loot':loot,'casting_weapons':m['casting_weapons'],'spawns':spawns.get(key,[])}
    profiles.append(record)
    suffix='' if p.stem.lower()==key else '_'+hashlib.sha256(str(p.relative_to(BASE)).encode()).hexdigest()[:8]
    target=OUT/'profiles'/(slug(m['name'])+suffix+'.md')
    hp=next((a['value'] for a in attrs if a['name']=='Health'),'—')
    index.append(f'| {esc(m["name"])} | {m["object_type"]}; {policy} | {hp} | {len(spells)} | {sum(bool(s["placements"]) for s in record["spawns"])} | {link(target,"Open")} |')
    lines=['# '+m['name'],'',f'Source: {link(p)}. Policy family: **{policy}**.','',
       'Resource ancestry: '+' → '.join(anc+[key]),'',
       '## Attributes','', 'Declared values; equipment, modifiers and AI session updates can change effective values. Blank bounds mean omitted, not zero.','',
       '| Attribute | Value | Minimum | Maximum | Max maximum |','|---|---:|---:|---:|---:|']
    lines += [f'| {esc(a["name"])} | {esc(a["value"])} | {a["min"]} | {a["max"]} | {a["maxmax"]} |' for a in attrs]
    lines += ['', '## MonsterInfo', '', 'Fields not read by keo’s MonsterInfo parser: '+(', '.join(unconsumed) or 'none')+'.', '',
      '```json',json.dumps({'declared':record['monster_info_declared'],'effective_parser_defaults_and_overrides':effective},indent=2),'```','',
      '## Skills and spells','','Eligibility is metadata/equipment eligibility, not proof this policy reaches every spell role. See systems manual and tactic appendix.','',
      '| Skill | Level | Census status | Role |','|---|---:|---|---|']
    lines += [f'| {esc(s["name"])} | {s["level"]} | {s["status"]} | {esc(s["reason"])} |' for s in m['skills']]
    lines += ['', 'Casting weapon candidates: '+(', '.join(w['name'] for w in m['casting_weapons']) or 'none')+'.','',
      '## Inventory and skinning','',link(inv) if inv else 'No species inventory file found.','',
      'Independent SFItem probabilities are independent rolls. A random group makes one cumulative [0,1) roll and can choose none; probabilities are not normalized. Group paths identify mutually exclusive siblings. Nested item attributes are preserved in profiles.json.','',
      '| Group | Resource | Quantity / range | Probability |','|---|---|---|---:|']
    for l in loot:lines.append(f'| {l["group"]} | {l.get("ResourceName","")} | {l.get("Quantity",str({k:v for k,v in l.items() if "Quantity" in k}))} | {l.get("Probability","")} |')
    lines += ['', '## Spawn declarations','', 'Respawn XML units are minutes; runtime termination code truncates the random minute sample before multiplying by 60. A declaration without placements is not evidence of an active spawn.','',
      '| Definition | Weight / sum | Count min–max | Radius | Respawn min–max | Nav type | Level / position |','|---|---|---|---:|---|---|']
    for s in record['spawns']:
        loc='; '.join(f'{q["level_id"]}: {q["position"]}' for q in s['placements']) or 'No placement in main table'
        lines.append(f'| {link(BASE/s["file"],s["name"])} | {s["weight"]}/{s["weight_total"]} | {s["count_min"]}–{s["count_max"]} | {s["radius"]} | {s["respawn_min_minutes"]}–{s["respawn_max_minutes"]} | {s["navmesh_type"]} | {loc} |')
    if not record['spawns']:lines.append('| None found | | | | | | Runtime/GM/event spawns may still exist |')
    target.write_text('\n'.join(lines)+'\n',encoding='utf-8')
(OUT/'species_index.md').write_text('\n'.join(index)+'\n',encoding='utf-8')
(OUT/'profiles.json').write_text(json.dumps(profiles,indent=2),encoding='utf-8')

# Exact formula definitions and spell dependency records: avoid inventing a universal damage value.
formulas=[]
for n in xml(DATA/'gamelogicinfo/skillfunctions.xml').findall('SFSkillFunction'):
    formulas.append({'skill':val(n,'SFSkillName/SFString'),'function':val(n,'SFSkillFunctionName/SFString'),'expression':val(n,'SFSkillFunctionContent/SFString')})
lines=['# Formula reference','', 'Exact local XML expressions. These describe raw function outputs, not final hit damage. See the manual for protection, caps, parry and modifiers.','']
for f in formulas:
    lines += ['## '+f['function']+' — '+f['skill'],'','```text',f['expression'],'```','']
(OUT/'formulas.md').write_text('\n'.join(lines),encoding='utf-8')

spell_records={}
def spell(name):
    name=name.lower()
    if name in spell_records:return
    p=DATA/'server/skill'/(name+'.xml')
    spell_records[name]={'source':str(p.relative_to(BASE)),'exists':p.exists()}
    if not p.exists():return
    r=xml(p);subs=[n.get('Value') for n in r.findall('SFSubSkillName/SFString')]
    spell_records[name].update(tree=skills.get(name),constraints=[flat(n) for n in r.findall('SFConstraint')],
       functions=sorted({n.get('Value') for n in r.findall('.//SFSkillFunctionName/SFString')}),
       targets=[flat(n) for n in r.findall('SFTargetInfo')],subskills=subs,all_fields=flat(r))
    for sub in subs:spell(sub)
for name in sorted(spell_names):spell(name)
(OUT/'spell_dependencies.json').write_text(json.dumps(spell_records,indent=2),encoding='utf-8')

# Indexed policy source, including all first-match order lists and gate bodies.
lines=['# Tactic policy source appendix','', 'Exact local source, indexed by method. Decompiled identifiers are retained so thresholds and first-match priority can be checked without guessing names. General explanation is in the systems manual.','']
for cls in ['cke','egj','kru','agj','ggh']:
    p=SRC/(cls+'.java');s=read(p)
    lines += ['## '+cls,'',link(p),'']
    for m in re.finditer(r'^    (?:public|private|protected) [^\n;=]+\([^\n]*\) \{',s,re.M):
        start=m.start(); pos=m.end();depth=1
        while pos<len(s) and depth:
            depth += (s[pos]=='{')-(s[pos]=='}');pos+=1
        line=s.count('\n',0,start)+1
        lines += ['### '+m.group(0).strip().removesuffix(' {'),'',f'Source line {line}.','', '```java',s[start:pos].strip(),'```','']
(OUT/'tactic_source.md').write_text('\n'.join(lines),encoding='utf-8')
# Policy qualification is separate from the earlier metadata/equipment census.
policy_rows=[]
for p in profiles:
    for s in p['skills']:
        if s['name'].lower() not in spell_records: continue
        status='CONDITIONAL'
        reason='Grounded family supports role selection; species branch, priority and tactic gates still apply.'
        if p['policy']=='unresolved':
            status='UNREGISTERED RESOURCE'
            reason='Resource file is absent from the resource tree; no normal resolved species identity/policy.'
        elif p['policy']=='egj (aquatic)':
            status='NO SPELL POLICY ROUTE'
            reason='Aquatic policy has swimming melee/movement tactics, not the grounded spell menu.'
        elif p['policy']=='kru (flying)':
            if p['name'].lower()=='r_dragon ice' and s['reason']=='short-range offense':
                status='POLICY BLOCKED'
                reason='Ice-dragon ctC flag excludes FLYSTOP, the short-spell route. FLYDIVE applies direct effects instead.'
            elif s['reason'] in ('long-range offense','short-range offense'):
                reason='FLYATTACK uses long offense; FLYSTOP uses short offense, subject to distinct tactic gates.'
            else:
                status='NO ORDINARY POLICY ROUTE'
                reason='Flying policy does not expose the grounded support/debuff menu.'
        policy_rows.append({'monster':p['name'],'spell':s['name'],'metadata_status':s['status'],'policy_status':status,'reason':reason})
(OUT/'policy_spell_audit.json').write_text(json.dumps(policy_rows,indent=2),encoding='utf-8')
lines=['# Spell assignments qualified by policy','','CONDITIONAL is not a runtime pass or a complete proof of every grounded special-family path. Metadata eligibility is preserved separately. No live tests were run.','','| Monster | Spell | Metadata | Policy status | Explanation |','|---|---|---|---|---|']
lines += ['| '+' | '.join(esc(r[k]) for k in ('monster','spell','metadata_status','policy_status','reason'))+' |' for r in policy_rows]
(OUT/'policy_spell_audit.md').write_text('\n'.join(lines)+'\n',encoding='utf-8')
# Fingerprint source supporting the manual, including host replacements where available.
for cls in ['keo','auo','lzi','btw','heq','fzn','xp','eal','auy','kfz','cgv','drx','kcf','kor','loa','gty','lft','jzj','dxl','imz','cat','lqb','kls','aph','duc','arw','abq','knq','fjr','hpf','lqx','ebs','hjp','lpr','kpp']:
    for p in [SRC/(cls+'.java'),HOST_SRC/(cls+'.java')]:
        if p.exists(): read(p)
for p in (HOST_SRC/'dfhost/services').glob('*.java'): read(p)
stats={'monsters':len(profiles),'spawn_definitions':spawn_count,'profiles_with_placed_spawns':sum(any(s['placements'] for s in p['spawns']) for p in profiles),
       'unique_resource_names':len({p['name'].lower() for p in profiles}),
       'duplicate_resource_names':{name:count for name,count in Counter(p['name'].lower() for p in profiles).items() if count>1},
       'policy_families':dict(Counter(p['policy'] for p in profiles)),'distinct_assigned_spells':len(spell_names),'server_spell_dependency_nodes':len(spell_records),
       'missing_spell_dependency_files':[n for n,s in spell_records.items() if not s['exists']],
       'monsterinfo_unconsumed_fields':dict(Counter(k for p in profiles for k in p['monster_info_not_read_by_keo'])),
       'policy_spell_statuses':dict(Counter(r['policy_status'] for r in policy_rows)),
       'missing_monster_definitions':census['missing_monsters'],'parse_errors':errors,'input_sha256':inputs}
(OUT/'manifest.json').write_text(json.dumps(stats,indent=2),encoding='utf-8')
print(json.dumps({k:v for k,v in stats.items() if k!='input_sha256'},indent=2))
