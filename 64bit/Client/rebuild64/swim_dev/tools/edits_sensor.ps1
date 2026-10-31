# swim_dev topic 'sensor' (src\sensor_requests.cpp): anchored edits, dot-sourced by integrate.ps1 (same Edit function).
# 1. mw_physics.hpp: the sensor ids of this module go to the physics (NativePhysics::request -> Extensions first).
#    Inserted at the START of the array so the end anchor '0x4d3,0x578,0x59e};' stays free for other fragments.
Edit 'native\middleware\mw_physics.hpp' 'constexpr uint16_t otherPhysicsRequests[]={0x87,' 'constexpr uint16_t otherPhysicsRequests[]={0x9c,0x9d,0xa1,0x180,0x209,0x20c,0x290,0x29f,0x33a,0x33b,0x33c,0x33d,0x33e,0x48f,0x52c,0x5ba,0x684,   // swim_dev sensor module
    0x87,'
# 2. mw_engine.cpp: engine scene / object / camera queries for the sensor module (behaviour-neutral for the engine).
$a = '        physicsHost_=std::make_unique<EnginePhysicsHost>(*world_);'
Edit 'native\middleware\mw_engine.cpp' $a ($a + "`n" + @'
        {   // swim_dev sensor module (swim_dev/src/sensor_requests.cpp): sphere / AOI scene, carrier positions, camera eye (0x209)
            extern std::function<std::vector<SceneNode>(const std::array<float,6>&)> physicsSensorNodes;
            extern std::function<bool(uint64_t,std::array<float,3>&)> physicsSensorObject,physicsSensorCamera;
            physicsSensorNodes=[this](const std::array<float,6>& box){return world_->sceneNodes(box);};
            physicsSensorObject=[this](uint64_t g,std::array<float,3>& p){std::array<float,4> q{};return world_->objectPose(g,p,q);};
            physicsSensorCamera=[this](uint64_t g,std::array<float,3>& p){const auto* c=cameras_.audioLookup(g);if(!c)return false;p=c->view.eye;return true;};
        }
'@.TrimEnd())
# 3. mw_combat.cpp (RISKIEST anchor: Codex edits this file): a 0x33c for a GUID that is not one of CombatRuntime's area
#    sensors falls through to the engine dispatch -> physics -> this module (01310b30 deletes every sensor kind).
Edit 'native\middleware\mw_combat.cpp' ' case 0x33c:{receipt=0xd0;engine=r.header[1];' ' case 0x33c:{if(!m.areas.count(r.header[1]))return false;receipt=0xd0;engine=r.header[1];'
