# Default/-Check: prepare only patched copies under audio_dev/out/icheck.
# -Apply: coordinator operation; NEVER run it during isolated development.
# All anchors validated before any files are written; Apply requires prior check
# and rejects originals changed since that check. No build/client/test is run.
param([switch]$Check,[switch]$Apply)
$ErrorActionPreference='Stop'
if($Check -and $Apply){throw 'Choose -Check or -Apply'}
$port=(Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if($port -ne $DfiRebuild64){throw 'Unexpected workspace'}
$checkRoot=Join-Path $port 'audio_dev\out\icheck'
$files=@('CMakeLists.txt','native\middleware\mw_engine.hpp','native\middleware\mw_engine.cpp','native\middleware\mw_camera.hpp','native\middleware\mw_world.hpp')
$text=@{};$hash=@{}
foreach($f in $files){$path=Join-Path $port $f;$text[$f]=[IO.File]::ReadAllText($path);$hash[$f]=(Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash}
if($Apply){
    $manifest=Join-Path $checkRoot 'original-sha256.json'
    if(-not (Test-Path -LiteralPath $manifest)){throw 'Run -Check first'}
    $prior=Get-Content -LiteralPath $manifest -Raw | ConvertFrom-Json
    foreach($f in $files){if($prior.$f -ne $hash[$f]){throw "Changed since -Check: $f. Re-run -Check and review."}}
}
function Edit([string]$f,[string]$old,[string]$new){
    $c=$text[$f];$crlf=$c.Contains("`r`n");$c=$c.Replace("`r`n","`n");$old=$old.Replace("`r`n","`n");$new=$new.Replace("`r`n","`n")
    $i=$c.IndexOf($old,[StringComparison]::Ordinal)
    if($i -lt 0 -or $c.IndexOf($old,$i+1,[StringComparison]::Ordinal) -ge 0){throw "Missing or nonunique anchor in ${f}: $old"}
    $c=$c.Substring(0,$i)+$new+$c.Substring($i+$old.Length);if($crlf){$c=$c.Replace("`n","`r`n")};$text[$f]=$c
}
$a='target_sources(SFMiddleWare64 PRIVATE native/region_objects.cpp native/actor_world.cpp)'
Edit 'CMakeLists.txt' $a ($a+"`n"+@'
# Isolated audio implementation: audio_dev/INTEGRATION.md (no isolated linkcheck in main build).
set(DF64_AUDIO_LINK_CHECK OFF CACHE BOOL "Audio standalone link check" FORCE)
add_subdirectory(audio_dev "${CMAKE_CURRENT_BINARY_DIR}/audio_dev")
target_link_libraries(SFMiddleWare64 PRIVATE dfaudio)
'@.TrimEnd())
Edit 'native\middleware\mw_engine.hpp' '#include "mw_physics.hpp"' "#include `"mw_physics.hpp`"`n#include `"audio_integration.hpp`""
$a='    GameWorld* world(){return world_.get();}'
Edit 'native\middleware\mw_engine.hpp' $a ($a+"`n    audio::AudioSystem* audio(){return audio_.get();}")
$a='    std::unique_ptr<GameWorld> world_;'
Edit 'native\middleware\mw_engine.hpp' $a ($a+"`n    std::unique_ptr<audio::AudioSystem> audio_; // destroy voices/worker before world")
$a='    const Camera* active()const;'
Edit 'native\middleware\mw_camera.hpp' $a ($a+"`n    const Camera* audioLookup(uint64_t id)const{const auto found=cameras_.find(id);return found==cameras_.end()?nullptr:&found->second;} // read-only audio relation lookup")
$a='    ui2d_=std::make_unique<ui2d::Ui2DSystem>'
Edit 'native\middleware\mw_engine.cpp' $a (@'
    // Audio is independent of D3D initialization; resource length replies work in NOSOUND mode.
    audio_=std::make_unique<audio::AudioSystem>(audio::AudioSystem::Host{
        [this](const Record& r){if(app_.java)app_.java->post(r);},
        audio::AudioSystem::originalGuid,
        audio::AudioSystem::originalReleaseGuid,
        [this](uint64_t id){if(audio_)audio_->removeRelations(id);},
        [this](uint64_t id,audio::AudioSystem::Pose& p){
            std::array<float,3> position{};std::array<float,4> rotation{};
            if(!world_||!world_->objectPose(id,position,rotation))return false;
            p.position={position[0],position[1],position[2]};p.rotation={rotation[3],rotation[0],rotation[1],rotation[2]};return true;},
        [this](uint64_t id,audio::AudioSystem::Pose& p){
            const auto* c=cameras_.audioLookup(id);if(!c)return false;
            p.position={c->view.eye[0],c->view.eye[1],c->view.eye[2]};
            p.rotation={c->view.rotation[3],c->view.rotation[0],c->view.rotation[1],c->view.rotation[2]};return true;}
    },dataRoot());
    (void)audio_->initializeOutput();
'@+$a)
$a='    switch(r.id){'
# There may be other switches elsewhere: anchor dispatch's first-request log and
# following UI branch is unstable during other agents' work. Scope the edit to
# the function by matching its signature, then insert just before its switch.
$f='native\middleware\mw_engine.cpp';$c=$text[$f];$start=$c.IndexOf('void ClientEngineModule::dispatch(const RecordPtr& rp){')
if($start -lt 0){throw 'dispatch signature missing'}
$i=$c.IndexOf($a,$start);if($i -lt 0){throw 'dispatch switch missing'}
$text[$f]=$c.Substring(0,$i)+"    if(audio_ && audio_->tryDispatch(r,clockTotal_))return; // includes audio relations, shared cache config observation`n"+$c.Substring($i)
$a='    if(!world_)return;'
Edit $f $a '    if(!world_){if(audio_)audio_->tick(clock.totalTime);return;}'
$a='    const bool have=cameras_.evaluate([this](uint64_t g,std::array<float,3>& p,std::array<float,4>& q){return world_->objectPose(g,p,q);},camera);'
Edit $f $a ($a+"`n"+@'
    if(audio_){
        audio_->tick(clock.totalTime); // evaluates actual camera/object audio relations before minimized/no-camera returns
    }
'@.TrimEnd())
$a='void ClientEngineModule::shutdown(){'
Edit $f $a ($a+'if(audio_)audio_->shutdown();')
# Last race check, before writing any copies/originals.
foreach($f in $files){if((Get-FileHash -LiteralPath (Join-Path $port $f) -Algorithm SHA256).Hash -ne $hash[$f]){throw "Changed while preparing: $f"}}
$dest=if($Apply){$port}else{$checkRoot}
foreach($f in $files){$out=Join-Path $dest $f;New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null;[IO.File]::WriteAllText($out,$text[$f],(New-Object Text.UTF8Encoding($false)))}
if(-not $Apply){[IO.File]::WriteAllText((Join-Path $checkRoot 'original-sha256.json'),($hash|ConvertTo-Json),(New-Object Text.UTF8Encoding($false)))}
Write-Output "Audio integration edits written to $dest"
