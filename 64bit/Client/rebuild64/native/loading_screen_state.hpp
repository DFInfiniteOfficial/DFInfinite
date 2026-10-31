#pragma once
namespace df64 {
// Original JNI00a5df80: first-show guard016aa8d0 starts1; global0198dda4
// drives resource workers and level amortizer01265dc0. Subsequent shows do not re-enable.
class LoadingScreenState {
 bool visible_=false,firstShow_=true,fast_=false;
public:
 void set(bool visible){visible_=visible;if(firstShow_&&visible){firstShow_=false;fast_=true;}else if(!visible)fast_=false;}
 bool visible()const{return visible_;}bool fastLoading()const{return fast_;}
};
}
