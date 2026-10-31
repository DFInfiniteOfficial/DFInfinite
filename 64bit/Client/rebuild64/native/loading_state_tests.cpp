#include "loading_screen_state.hpp"
#include "world_level_database.hpp"
#include <iostream>
int main(){try{
 int checks=0;auto check=[&](bool ok,const char* why){++checks;if(!ok)throw std::runtime_error(why);};df64::LoadingScreenState screen;
 check(!screen.visible()&&!screen.fastLoading(),"original initial flags");screen.set(false);check(!screen.fastLoading(),"initial hide does not consume first show");screen.set(true);check(screen.visible()&&screen.fastLoading(),"first show enables boost");screen.set(true);check(screen.fastLoading(),"repeated visible keeps boost");screen.set(false);check(!screen.visible()&&!screen.fastLoading(),"hide clears boost");screen.set(true);check(screen.visible()&&!screen.fastLoading(),"later show does not reenable boost");
 size_t inserted=0;df64::LevelDatabaseSettings settings;settings.useObjectsPerFrame=true;settings.objectsPerFrame=1;
 df64::WorldLevelDatabase db(settings,{[&](size_t,size_t){++inserted;},[](size_t,size_t){},[](size_t){return true;},{}});
 db.registerLevel("fixture",{{0,0,0},10},100);auto camera=df64::CameraLoadSpheres::javaDefaults();camera.loadCenter={0,0,0};db.run(camera,{1,.1,.1});check(inserted==1,"normal original per-frame budget");db.fastLoading(true);db.run(camera,{2,.1,.1});check(inserted==11,"original fast flag multiplies insertion budget tenfold");db.fastLoading(false);db.run(camera,{3,.1,.1});check(inserted==12,"normal budget restored after hide");
 std::cout<<checks<<" original loading-state/budget checks passed\n";return 0;
}catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}}
