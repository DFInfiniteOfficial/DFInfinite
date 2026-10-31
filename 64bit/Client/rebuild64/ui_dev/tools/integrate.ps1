# Applies the INTEGRATION.md edits (sections 1-5) as exact text replacements.
#   Default (-Check): copies the six affected files into rebuild64\ui_dev\out\icheck (mirrored paths), patches the
#   COPIES and leaves the originals untouched. Used to verify the anchors and to compile the patched sources.
#   -Apply: patches the real files in rebuild64 (coordinator only, after the test/fix agent is done).
# Every anchor must match exactly once, otherwise nothing is written.
param([switch]$Apply)
$ErrorActionPreference = 'Stop'
$port = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$dest = if ($Apply) { $port } else { Join-Path $port 'ui_dev\out\icheck' }
$files = @('CMakeLists.txt','native\middleware\mw_world.hpp','native\middleware\mw_world.cpp','native\middleware\mw_engine.hpp','native\middleware\mw_engine.cpp','native\middleware\mw_natives.cpp')
$text = @{}
foreach ($f in $files) { $text[$f] = [IO.File]::ReadAllText((Join-Path $port $f)) }
function Edit([string]$file, [string]$old, [string]$new) {
    $c = $text[$file]; $old = $old.Replace("`r`n", "`n"); $new = $new.Replace("`r`n", "`n")
    $crlf = $c.Contains("`r`n"); if ($crlf) { $c = $c.Replace("`r`n", "`n") }
    $i = $c.IndexOf($old); if ($i -lt 0) { throw "anchor not found in ${file}: $old" }
    if ($c.IndexOf($old, $i + 1) -ge 0) { throw "anchor not unique in ${file}: $old" }
    $c = $c.Substring(0, $i) + $new + $c.Substring($i + $old.Length)
    if ($crlf) { $c = $c.Replace("`n", "`r`n") }
    $text[$file] = $c
}
# 1. CMakeLists.txt
$a = 'target_sources(SFMiddleWare64 PRIVATE native/region_objects.cpp native/actor_world.cpp)'
Edit 'CMakeLists.txt' $a ($a + "`n" + @'
target_sources(SFMiddleWare64 PRIVATE ui_dev/src/ui2d_scene.cpp ui_dev/src/ui2d_system.cpp ui_dev/src/ui2d_d3d9.cpp)
target_include_directories(SFMiddleWare64 PRIVATE ui_dev/src)
add_custom_command(TARGET SFMiddleWare64 POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_if_different "${CMAKE_CURRENT_SOURCE_DIR}/toolchain/d3dx-9.29.952.8/build/native/release/bin/x64/D3DX9_43.dll" "$<TARGET_FILE_DIR:SFMiddleWare64>/D3DX9_43.dll")
'@.TrimEnd())
# 2. mw_world.hpp / .cpp
Edit 'native\middleware\mw_world.hpp' '#include <memory>' "#include <memory>`n#include <functional>"
$a = '    WorldFrameStats frame(const SceneCamera& camera,double totalTime,double frameTime);'
Edit 'native\middleware\mw_world.hpp' $a ($a + "`n" + @'
    // 2D UI layer (ui_dev/INTEGRATION.md): overlay() runs after the 3D scene, immediately before EndScene (01210be0 is
    // the last call before EndScene in 012c6340); lost() runs when Present reports D3DERR_DEVICELOST.
    IDirect3DDevice9* device();
    void overlay(std::function<void()> draw,std::function<void()> lost);
    // Frame without a scene camera (load screen before Java creates a camera): clear, 2D pass, present.
    WorldFrameStats overlayFrame();
'@.TrimEnd())
$a = '    uint64_t frameIndex=0;uint32_t localGuid=0;'
Edit 'native\middleware\mw_world.cpp' $a ($a + "`n    std::function<void()> overlay,onLost;")
Edit 'native\middleware\mw_world.cpp' '    }catch(...){device->EndScene();throw;}' "        if(m.overlay)m.overlay();`n    }catch(...){device->EndScene();throw;}"
$a = '    if(hr==D3DERR_DEVICELOST){m.lost=true;logWarn("GameWorld","D3D9 device lost");}'
Edit 'native\middleware\mw_world.cpp' $a '    if(hr==D3DERR_DEVICELOST){m.lost=true;logWarn("GameWorld","D3D9 device lost");if(m.onLost)m.onLost();}'
$c = $text['native\middleware\mw_world.cpp'].TrimEnd(); if (-not $c.EndsWith('}')) { throw 'mw_world.cpp: unexpected end' }
$text['native\middleware\mw_world.cpp'] = $c.Substring(0, $c.Length - 1) + @'
IDirect3DDevice9* GameWorld::device(){return impl_->device.Get();}
void GameWorld::overlay(std::function<void()> draw,std::function<void()> lost){impl_->overlay=std::move(draw);impl_->onLost=std::move(lost);}
WorldFrameStats GameWorld::overlayFrame(){
    auto& m=*impl_;WorldFrameStats stats;auto* device=m.device.Get();
    if(m.lost)return stats;
    D3DVIEWPORT9 viewport{0,0,m.width,m.height,0,1};graphicsCheck(device->SetViewport(&viewport),"overlay viewport");
    graphicsCheck(device->Clear(0,nullptr,D3DCLEAR_TARGET|D3DCLEAR_ZBUFFER,0xff000000,1,0),"overlay clear");
    graphicsCheck(device->BeginScene(),"overlay begin scene");
    try{if(m.overlay)m.overlay();}catch(...){device->EndScene();throw;}
    graphicsCheck(device->EndScene(),"overlay end scene");
    const HRESULT hr=device->Present(nullptr,nullptr,nullptr,nullptr);
    if(hr==D3DERR_DEVICELOST){m.lost=true;logWarn("GameWorld","D3D9 device lost");if(m.onLost)m.onLost();}
    else{graphicsCheck(hr,"overlay present");stats.presented=true;}
    return stats;
}
}
'@
# 3. mw_engine.hpp
Edit 'native\middleware\mw_engine.hpp' '#include "mw_physics.hpp"' "#include `"mw_physics.hpp`"`n#include `"ui_integration.hpp`""
$a = '    GameWorld* world(){return world_.get();}'
Edit 'native\middleware\mw_engine.hpp' $a ($a + "`n    ui2d::Ui2DSystem* ui2d(){return ui2d_.get();}")
$a = '    std::unique_ptr<GameWorld> world_;'
Edit 'native\middleware\mw_engine.hpp' $a ($a + "`n    std::unique_ptr<ui2d::Ui2DSystem> ui2d_;   // after world_: destroyed first (releases D3DX objects before the device)`n    int lastActive_=-1;")
# 4. mw_engine.cpp
Edit 'native\middleware\mw_engine.cpp' '#include "proxy_structs.gen.hpp"' "#include `"proxy_structs.gen.hpp`"`n#include `"ui2d_d3d9.hpp`""
$a = '    cameras_.onCreate=[this]'
Edit 'native\middleware\mw_engine.cpp' $a (@'
    // 2D UI layer (SF2DRequestManager 01314d00 / SF2DSceneManager 01210be0): ui_dev/INTEGRATION.md.
    ui2d_=std::make_unique<ui2d::Ui2DSystem>(ui2d::Ui2DSystem::Host{
        [this](const Record& rec){if(app_.java)app_.java->post(rec);},
        [this](uint64_t hint){return world_?world_->newLocalGuid(hint):hint;}});
    if(world_){
        try{ui2d_->backend(ui2d::createD3D9Backend(world_->device(),dataRoot()/L"texture"));}
        catch(const std::exception& e){logError("ClientEngine",std::string("2D layer unavailable: ")+e.what());
            Unimplemented::get().report("2D layer",0,"D3D9 backend",e.what());}
        world_->overlay([this]{if(ui2d_)ui2d_->render();},[this]{if(ui2d_)ui2d_->deviceLost();});
    }
'@ + $a)
$a = "    const auto& r=*rp;if(++handled_[r.id]==1)logInfo(`"ClientEngine`",`"first request `"+std::to_string(r.id)+`" (`"+r.name()+`")`");`n    switch(r.id){"
Edit 'native\middleware\mw_engine.cpp' $a ($a.Replace("`n    switch(r.id){", "`n    if(ui2d::Ui2DSystem::handles(r.id)){ui2d_->dispatch(r);return;}   // receipts 0xdb ny, 0x62d -> 0x62e imi`n    switch(r.id){"))
Edit 'native\middleware\mw_engine.cpp' '    if(!have){if(!bootCamera_.valid)return;camera=bootCamera_;}' @'
    if(ui2d_ && app_.window){   // focus hook: hardware cursor re-applied after re-activation
        const int active=GetForegroundWindow()==app_.window->handle()?1:0;
        if(active!=lastActive_){lastActive_=active;ui2d_->windowActive(active!=0);}
    }
    if(!have){
        if(!bootCamera_.valid){
            // No scene camera yet (load screen): the original frame still runs the 2D pass on an empty scene.
            if(!(app_.window && app_.window->state()==window_state::minimized)){
                try{(void)world_->overlayFrame();}catch(const std::exception& e){Unimplemented::get().report("world frame",0,"GameWorld::overlayFrame",e.what());}
            }
            return;
        }
        camera=bootCamera_;
    }
'@.TrimEnd()
# 5. mw_natives.cpp
Edit 'native\middleware\mw_natives.cpp' '#include "mw_window.hpp"' "#include `"mw_window.hpp`"`n#include `"ui_integration.hpp`""
Edit 'native\middleware\mw_natives.cpp' 'void JNICALL n_setNewInputMethod(JNIEnv*,jclass,jboolean b){if(hid())hid()->newInputMethod(b!=JNI_FALSE);}' 'void JNICALL n_setNewInputMethod(JNIEnv*,jclass,jboolean b){if(hid())hid()->newInputMethod(b!=JNI_FALSE);ui2d::setNewInputMethod(b!=JNI_FALSE);}   // 00a5dcf0 also writes 0198ddb3 [D]'
foreach ($f in $files) {
    $out = Join-Path $dest $f
    New-Item -ItemType Directory -Force (Split-Path $out) | Out-Null
    $orig = [IO.File]::ReadAllBytes((Join-Path $port $f))
    $bom = $orig.Length -ge 3 -and $orig[0] -eq 0xEF -and $orig[1] -eq 0xBB -and $orig[2] -eq 0xBF
    [IO.File]::WriteAllText($out, $text[$f], (New-Object Text.UTF8Encoding($bom)))
}
Write-Output ("integration edits written to " + $dest)
