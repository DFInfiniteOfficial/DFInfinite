#pragma once
#include "proxy_runtime.hpp"
#include "mw_camera.hpp"
#include <functional>
#include <memory>
namespace df64::mw {
class GameWorld;
class CombatRuntime {
public:
 using Post=std::function<void(const Record&)>;
 CombatRuntime(GameWorld&,CameraManager&,Post,int width,int height);
 ~CombatRuntime();
 bool dispatch(const Record&,double now);
 void tick(double now);
 // L3-22: sensor evaluation rate in Hz (<=0 = every tick, the previous behaviour). Default 60.
 void sensorRate(double hz);
 void screenSize(int width,int height);   // [2026-10-30] render size after a live resize (screen pick rays)
 void gravity(const std::array<float,3>&);
private:struct Impl;std::unique_ptr<Impl> impl_;
};
}
