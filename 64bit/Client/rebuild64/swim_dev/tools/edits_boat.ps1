# Boat topic edits (dot-sourced by integrate.ps1; Edit = anchored replacement, every anchor exactly once).
# native/physics_sim.hpp: two Simulation hooks, behaviour unchanged while unset (boat_requests.cpp installs them):
#   boatConstrain - 0133ec20 calls 013d48b0 instead of 013d3f10 for LargeBoat/MediumBoat bodies (penetration and hit case).
#   sweepSkip     - 013d9160 pair filter of a body driven by a boat controller (MinObjectCollisionRadius, skipped types).
$p = 'native\physics_sim.hpp'
$a = '    void respond(Body& b,Info& info,bool& done,bool refresh){'
Edit $p $a (@'
public:
    // swim_dev boat hooks (boat_requests.cpp): boatConstrain returns true when it handled the body (result in ok);
    // sweepSkip drops a static pair from sweep(). Unset: behaviour unchanged.
    std::function<bool(const Body&,const std::vector<V3>&,const V3&,bool,V3&,bool&)> boatConstrain;
    std::function<bool(const Body&,const StaticObject&)> sweepSkip;
private:
    bool constrainFor(const Body& b,const V3& p,bool includeP,V3& out)const{
        const auto n=normals(b);bool ok=false;
        if(boatConstrain && boatConstrain(b,n,p,includeP,out,ok))return ok;
        return constrainDirection(n,p,includeP,0.005f,out);
    }
'@ + "`n" + $a)
Edit $p 'V3 out{};const bool ok=constrainDirection(normals(b),dir,false,0.005f,out);   // boats use 013d48b0 (not reproduced)' 'V3 out{};const bool ok=constrainFor(b,dir,false,out);   // 013d3f10 (boats 013d48b0: swim_dev boatConstrain)'
Edit $p 'if(constrainDirection(normals(b),remDir,true,0.005f,out)){' 'if(constrainFor(b,remDir,true,out)){'
Edit $p '            if(o.physicsType&ignoreMask)return;' "            if(o.physicsType&ignoreMask)return;`n            if(sweepSkip && sweepSkip(b,o))return;   // swim_dev boat: 013d9160 boat-controller pair filter"
