# Applies the swim_dev INTEGRATION.md edits as exact anchored text replacements.
#   Default (check): patches COPIES under rebuild64\swim_dev\out\icheck (mirrored paths). It also copies, unmodified,
#   every other native\*.hpp that includes "physics_sim.hpp", so a TU compiled from icheck sees only the patched
#   physics_sim.hpp. The isolated CMake (swim_dev\CMakeLists.txt) then compiles the patched sources.
#   -Apply: patches the real files in rebuild64 (coordinator only, after the other agent is done; RERUN the check first:
#   physics_sim.hpp / mw_physics.* / mw_engine.cpp are being edited by another agent).
# Base edits (sections 1-3 of INTEGRATION.md) are below; topic edits live in tools\edits_*.ps1 (dot-sourced in name
# order, same Edit function). Every anchor must match exactly once, otherwise nothing is written.
param([switch]$Apply)
$ErrorActionPreference = 'Stop'
$port = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$dest = if ($Apply) { $port } else { Join-Path $port 'swim_dev\out\icheck' }
$text = [ordered]@{}
function Load([string]$file) { if (-not $text.Contains($file)) { $text[$file] = [IO.File]::ReadAllText((Join-Path $port $file)) } }
function Edit([string]$file, [string]$old, [string]$new) {
    Load $file
    $c = $text[$file]; $old = $old.Replace("`r`n", "`n"); $new = $new.Replace("`r`n", "`n")
    $crlf = $c.Contains("`r`n"); if ($crlf) { $c = $c.Replace("`r`n", "`n") }
    $i = $c.IndexOf($old, [StringComparison]::Ordinal); if ($i -lt 0) { throw "anchor not found in ${file}: $old" }
    if ($c.IndexOf($old, $i + 1, [StringComparison]::Ordinal) -ge 0) { throw "anchor not unique in ${file}: $old" }
    $c = $c.Substring(0, $i) + $new + $c.Substring($i + $old.Length)
    if ($crlf) { $c = $c.Replace("`n", "`r`n") }
    $text[$file] = $c
}
foreach ($f in @('CMakeLists.txt','native\physics_sim.hpp','native\middleware\mw_physics.cpp')) { Load $f }
if ($text['native\physics_sim.hpp'].Contains('controllerStep')) { throw 'native\physics_sim.hpp already contains the swim_dev hooks' }
# 1. CMakeLists.txt: the extension layer (physics_ext.cpp + every *_requests.cpp module).
$a = 'target_sources(SFMiddleWare64 PRIVATE native/middleware/net_codec.cpp native/middleware/mw_net.cpp)'
Edit 'CMakeLists.txt' $a ($a + "`n" + @'
# Physics extension layer: swim/ladder/mount/boat/... controllers, water query, extra sensors (swim_dev/INTEGRATION.md).
file(GLOB DF64_PHYSEXT_SOURCES CONFIGURE_DEPENDS swim_dev/src/physics_ext.cpp swim_dev/src/*_requests.cpp)
target_sources(SFMiddleWare64 PRIVATE ${DF64_PHYSEXT_SOURCES})
target_include_directories(SFMiddleWare64 PRIVATE swim_dev/src)
'@.TrimEnd())
# 2. native/physics_sim.hpp (class Simulation; behaviour unchanged while the hooks are empty)
$p = 'native\physics_sim.hpp'
$a = '    std::function<void(Body&)> doubleJump;'
Edit $p $a (@'
    // swim_dev hooks (physics extension layer; swim_dev/INTEGRATION.md):
    // controllerStep = vtbl+0x20 for bodies without a walk controller, controllerPost = vtbl+0x24 after the collision,
    // controllerRest = vtbl+0x2c (returns false when the body has none), waterQuery replaces waterUpdate,
    // frameReset = vtbl+0x28 after a frame with steps, extStepBegin / extStepEnd = start / end of every step.
    std::function<void(Body&)> controllerStep,controllerPost,waterQuery;
    std::function<bool(const Body&,bool&,bool&)> controllerRest;
    std::function<void()> frameReset,extStepBegin,extStepEnd;
'@ + "`n" + $a)
Edit $p '}else if(b.controller){ctrl=b.controller.get();walkStep(*ctrl,b);}' '}else if(b.controller){ctrl=b.controller.get();walkStep(*ctrl,b);}else if(controllerStep)controllerStep(b);'
Edit $p 'if(ctrl)walkPost(*ctrl,b);' 'if(ctrl)walkPost(*ctrl,b);else if(controllerPost)controllerPost(b);'
Edit $p 'if(b.controller){   // 012d8200 [D]' 'if(controllerRest && controllerRest(b,stable,rest)){}   // swim_dev: extension controller vtbl+0x2c
        else if(b.controller){   // 012d8200 [D]'
Edit $p ')waterUpdate(b);}' '){if(waterQuery)waterQuery(b);else waterUpdate(b);}}'
Edit $p '        ++stats_.steps;' "        ++stats_.steps;`n        if(extStepBegin)extStepBegin();"
Edit $p '        if(stepEnd)stepEnd();' "        if(stepEnd)stepEnd();`n        if(extStepEnd)extStepEnd();"
Edit $p '        return steps;' "        if(steps && frameReset)frameReset();`n        return steps;"
$a = '    // 0133e8c0 [D]: stick to the ground'
Edit $p $a (@'
public:
    // 0133e8c0 [D] with the caller's direction and distance (ladder snap 012deb50; swim_dev/INTEGRATION.md).
    bool stickAlong(Body& b,const V3& dir,float dist){
        const Fix3 delta{truncF(dir[0]*dist*kFix),truncF(dir[1]*dist*kFix),truncF(dir[2]*dist*kFix)};
        const Fix3 probe=fadd(b.cur,delta);Info info;std::vector<Contact> ignored;
        if(!sweep(b,b.cur,probe,0,info,ignored) || !info.hit)return false;
        if(!(b.slopeLimit>acosClamped(dot(info.contact.normal,kUp))))return false;
        addContact(b,info.contact);
        b.next=fadd(fixScale(delta,info.toi),b.cur);b.nextVel=b.vel;commit(b);++stats_.groundSnaps;return true;
    }
private:

'@ + $a)
# 3. native/middleware/mw_physics.cpp (NativePhysics)
$m = 'native\middleware\mw_physics.cpp'
Edit $m '#include "../world_collision.hpp"' "#include `"../world_collision.hpp`"`n#include `"physics_ext.hpp`""
$a = '    Simulation sim_;'
Edit $m $a ($a + "`n" + @'
    // Physics extension layer (swim_dev): controllers/requests/sensors NativePhysics does not implement. Declared after
    // sim_ (destroyed first); the lambdas run only after construction.
    physext::Extensions ext_{sim_,world_.scene(),physext::Host{
        [this](uint64_t hint){return host_.newGuid(hint);},
        [this](uint64_t guid,const Fix3& p,const Q4& q){host_.setPose(guid,p,q);},
        [this](RecordPtr rec){responses_.push_back(std::move(rec));},
        [this](uint64_t guid){std::string why;return ensureBody(guid,why);},{}}};
'@.TrimEnd())
$a = "        switch(r.id){`n        case physics_ids::walkController:"
Edit $m $a (@'
        if(ext_.handles(r.id)){   // swim_dev modules; receipt 0xce (013326c0) unless the module posts its own (sensors 0xd0)
            bool own=false;uint64_t created=lastControllerGuid_;result=ext_.request(r,created,own);
            lastControllerGuid_=created;if(!own)receiptCdg(r,result);return result;
        }
'@ + $a)
$a = '        if(mask&8){   // 012e85d0: attach controller'
Edit $m $a (@'
        if(mask&8)ext_.detachBody(b->guid);   // swim_dev: an attach replaces the controller of the body (dyn +0xdc)
        if((mask&8) && ext_.owns(m.iQX.value_or(0))){   // swim_dev: extension controller (012e85d0)
            for(auto& entry:streams_)if(entry.second.object==b->guid)detachStream(entry.second);
            if(b->controller){b->controller->attached=false;b->controller.reset();}
            ext_.attach(m.iQX.value_or(0),*b);Simulation::wake(*b);
        }else
'@ + $a)
Edit $m '        if(mask&0x10){   // 012e8df0: detach' "        if(mask&0x10){   // 012e8df0: detach`n            ext_.detachBody(b->guid);"
Edit $m '        sim_.removeBody(guid);' "        ext_.bodyRemoved(guid);`n        sim_.removeBody(guid);"
Edit $m 'visualAttachments_.change(sim_,walk_,other_,g,attach,collision)' 'visualAttachments_.change(sim_,walk_,ext_.controllers(),g,attach,collision)'
Edit $m '        sim_.run(totalTime);' "        sim_.run(totalTime);`n        ext_.frame(totalTime);"
# Topic edits (tools\edits_*.ps1).
foreach ($frag in (Get-ChildItem (Join-Path $PSScriptRoot 'edits_*.ps1') -ErrorAction SilentlyContinue | Sort-Object Name)) { . $frag.FullName }
if ($Apply) {
    # Rerun-check guard: tools\compile.ps1 writes out\icheck.ok after a successful check + compile. Refuse when any file
    # this script patches (or any swim_dev source/fragment) changed after that stamp.
    $stamp = Join-Path $port 'swim_dev\out\icheck.ok'
    if (-not (Test-Path $stamp)) { throw 'run swim_dev\tools\compile.ps1 (check mode) first' }
    $t = (Get-Item $stamp).LastWriteTimeUtc
    $inputs = @($text.Keys | ForEach-Object { Join-Path $port $_ }) + @(Get-ChildItem (Join-Path $port 'swim_dev\src'), (Join-Path $port 'swim_dev\tools') -File | ForEach-Object { $_.FullName })
    $stale = @($inputs | Where-Object { (Get-Item $_).LastWriteTimeUtc -gt $t })
    if ($stale.Count) { throw ('changed since the last successful check, rerun swim_dev\tools\compile.ps1: ' + ($stale -join ', ')) }
}
foreach ($f in $text.Keys) {
    $out = Join-Path $dest $f
    New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
    $orig = [IO.File]::ReadAllBytes((Join-Path $port $f))
    $bom = $orig.Length -ge 3 -and $orig[0] -eq 0xEF -and $orig[1] -eq 0xBB -and $orig[2] -eq 0xBF
    [IO.File]::WriteAllText($out, $text[$f], (New-Object Text.UTF8Encoding($bom)))
}
if (-not $Apply) {
    # Unmodified copies of every other header of native\ and native\middleware\ (quoted includes search the including
    # file's own directory first, and headers include each other by relative paths such as "../world_collision.hpp":
    # without the copies a TU compiled from icheck would mix the patched and the unpatched physics_sim.hpp).
    foreach ($dir in @('native','native\middleware')) {
        Get-ChildItem (Join-Path $port $dir) -File | Where-Object { $_.Extension -in '.hpp','.h' -and -not $text.Contains($dir + '\' + $_.Name) } | ForEach-Object {
            New-Item -ItemType Directory -Force (Join-Path $dest $dir) | Out-Null
            Copy-Item $_.FullName (Join-Path $dest ($dir + '\' + $_.Name)) -Force
        }
    }
}
Write-Output ("integration edits written to " + $dest + " (" + (($text.Keys) -join ', ') + ")")
