# swim_dev topic "platform" (src/platform_physics.hpp, src/platform_requests.cpp): anchored edits, dot-sourced by
# integrate.ps1 after the base edits. Behaviour is unchanged while the hooks are empty.
$p = 'native\physics_sim.hpp'
# 1. Hooks: 013d9160 pair filter, other bodies as sweep candidates, dynamic contact refresh, 0125e940 ladder test,
#    0133d380 with an ignore mask (platform carry 0133e5a0).
$a = '    struct Info {float toi=1.0f;bool hit=false,pen=false;Contact contact;};'
Edit $p $a (@'
public:
    // swim_dev platform hooks (swim_dev/src/platform_physics.hpp): pairFilter = 013d9160 type filter of a sweep
    // candidate (false = skipped), dynamicObjects = other bodies offered as sweep candidates (012e5ae0), dynamicObject =
    // such a body by GUID for the contact refresh, ladderContact = 0125e940 facing test (0xd5 sensor).
    std::function<bool(const Body&,const StaticObject&)> pairFilter;
    std::function<void(const Body&,const std::array<float,6>&,const std::function<void(const StaticObject&)>&)> dynamicObjects;
    std::function<const StaticObject*(uint64_t)> dynamicObject;
    std::function<bool(const Body&)> ladderContact;
    // 0133d380 with an ignore mask (platform carry 0133e5a0: 0xc00c0).
    void collideMasked(Body& b,uint32_t ignoreMask){collide(b,ignoreMask);}
private:
'@ + "`n" + $a)
# 2. Contact refresh (0133c1f0 / 01392120) of dynamic contacts against the other body.
Edit $p (@'
        if(c.otherDynamic)return false;   // dynamic-vs-dynamic contacts are not produced by this port
        const auto* o=scene_.find(c.other);if(!o || !o->enabled || !o->shape || c.sphere>=b.spheres.size())return false;
'@) (@'
        const StaticObject* o=nullptr;   // swim_dev platform: a dynamic contact is refreshed against the other body
        if(c.otherDynamic){if(!dynamicObject)return false;o=dynamicObject(c.other);}else o=scene_.find(c.other);
        if(!o || !o->enabled || !o->shape || c.sphere>=b.spheres.size())return false;
'@)
# 3. Sweep (012e5ae0): one pair lambda for the static scene and the other bodies; 013d9160 filter.
#    (The line '            if(o.physicsType&ignoreMask)return;' between the two anchors belongs to the boat fragment.)
Edit $p '        scene_.query(sweptBox(b,from,to),[&](const StaticObject& o){' (@'
        bool dynamicPass=false;   // swim_dev platform: other bodies go through the same pair test (dynamicObjects)
        const auto pair=[&](const StaticObject& o){
'@.TrimEnd())
Edit $p '            Info info;pairSweep(b,o,from,to,info,pens);' (@'
            if(pairFilter && !pairFilter(b,o))return;   // swim_dev platform: 013d9160 SFCollisionDetector type filter
            const size_t firstPen=pens.size();Info info;pairSweep(b,o,from,to,info,pens);
            if(dynamicPass){for(size_t k=firstPen;k<pens.size();++k)pens[k].otherDynamic=true;info.contact.otherDynamic=true;}
'@.TrimEnd())
Edit $p (@'
            chosen=info;any=true;
        });
        if(any){if(chosen.pen)++stats_.penetrations;else ++stats_.hits;}
'@) (@'
            chosen=info;any=true;
        };
        scene_.query(sweptBox(b,from,to),pair);
        if(dynamicObjects){dynamicPass=true;dynamicObjects(b,sweptBox(b,from,to),pair);}
        if(any){if(chosen.pen)++stats_.penetrations;else ++stats_.hits;}
'@)
# 4. 0133d380 ignore mask parameter (0 in the normal step).
Edit $p (@'
    void collide(Body& b){
        std::vector<Contact> pens;
        for(int32_t i=0;i<s_.iterations;++i){
            pens.clear();Info info;const bool any=sweep(b,b.cur,b.next,0,info,pens);
'@) (@'
    void collide(Body& b,uint32_t ignoreMask=0){
        std::vector<Contact> pens;
        for(int32_t i=0;i<s_.iterations;++i){
            pens.clear();Info info;const bool any=sweep(b,b.cur,b.next,ignoreMask,info,pens);
'@)
$m = 'native\middleware\mw_physics.cpp'
# 5. 0xd5 hyz LadderContact: facing test 0125e940 (Contact = LadderContact when there is no other contact, 013f6500).
Edit $m '                h.brP=ladder;                                    // LadderContact [I: facing test of 0125e940 not reproduced]' (@'
                if(sim_.ladderContact)ladder=sim_.ladderContact(*b);   // swim_dev platform: 0125e940 facing test [D]
                h.brP=ladder;                                    // LadderContact
'@.TrimEnd())
# 6. 0x88 mask 0x20 (012e9250 [D] + response 0x387 ffs built by 0100e750 [D], posted by 01332c50 [D]).
Edit $m '        if(mask&0x20)Unimplemented::get().report("physics modify",r.id,r.name(),"mask 0x20 (012e9250 + response 0100e750) not recovered");' (@'
        if(mask&0x20){   // swim_dev platform: 012e9250 [D] -> response 0x387 ffs (0100e750 [D])
            bool driven=b->controller!=nullptr || ext_.driving(b->guid)!=nullptr;   // dynamics +0xdc != 0
            for(const auto& entry:streams_)if(entry.second.attached && entry.second.object==b->guid)driven=true;
            if(!driven)return -1;   // no controller: the handler returns -1 (0x40 / 0x80 not applied)
            // gbg: 1, or for a compound object (+0x84 active, boats/tanks) its 0x13 movement sensor +0x54 >= +0x50
            // (no compound objects in this port). ada/pt = request +8 / +0x18 [I field mapping], ckF 0, cW 0.
            px::P903_ffs f;f.ada=m.ada;f.ckF=0;f.pt=m.GUID;f.cW=0;f.gbg=true;responses_.push_back(f.to());
        }
'@.TrimEnd())
