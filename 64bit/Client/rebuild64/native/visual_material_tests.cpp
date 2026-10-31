#include "../visual_dev/src/material_colour.hpp"
#include <iostream>
#include <limits>
using namespace df64;
int main(){int checks=0;auto check=[&](bool v){++checks;if(!v)throw std::runtime_error("material colour check");};
 auto r=mw::makeRecord(279);r->fields[0]=0.75;r->fields[1]=0.0;r->fields[2]=0.25;r->fields[3]=0.5;
 check(visual::materialColour(r)==std::array<float,4>{0,0.25f,0.5f,0.75f});
 r->fields[1]=1.0;check(visual::materialColour(r)[0]==1.0f);
 bool rejected=false;try{visual::materialColour(mw::makeRecord(239));}catch(const std::exception&){rejected=true;}check(rejected);
 r->fields[1]=std::numeric_limits<double>::infinity();rejected=false;try{visual::materialColour(r);}catch(const std::exception&){rejected=true;}check(rejected);
 std::cout<<checks<<" material vector checks passed\n";return 0;}
