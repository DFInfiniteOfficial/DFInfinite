import java.util.*;
/** TEST ONLY. Loopback JDI, invokes the existing GUI item/skill APIs on its GUI poll thread.
 * No packet fabrication, gameplay replacement, or server state writes. */
public final class CombatClientCommands {
 // Local QA only: operate the original environmental objects and retain their
 // original properties for restoration. No native request or network fabrication.
 private static iua weatherRain;private static ead weatherSnow;
 private static boolean savedWeather=false,rainWasActive,snowWasActive;
 private static float rainWasIntensity,snowWasIntensity;
 private static String weather(String argument){
  bdf body=DfAim.mover().dy().bu();spenefett.gamelogic.framework.objectspace.SFObjectSpaceManager environment=body.getMessageDelegator().aKm().bkz();
  iua rain=(iua)environment.br(bvd.cYU);ead snow=(ead)environment.br(bvd.cYV);
  if(rain==null||snow==null)return "ORIGINAL WEATHER OBJECTS NOT READY";
  String[] words=argument.trim().toLowerCase(java.util.Locale.ROOT).split(" +");
  if(words[0].equals("status"))return "ORIGINAL WEATHER rain="+rain.bKh()+" intensity="+rain.C(2)+" atom="+(rain.ayh()!=null)+" snow="+snow.ayi()+" intensity="+snow.ayj()+" atom="+(snow.ayh()!=null);
  if(words[0].equals("restore")){
   if(!savedWeather)return "NO QA WEATHER SNAPSHOT";
   weatherRain.iq(rainWasIntensity);weatherRain.mt(rainWasActive);weatherRain.ayf();weatherSnow.fo(snowWasIntensity);weatherSnow.gy(snowWasActive);weatherSnow.ayf();savedWeather=false;
   return "ORIGINAL WEATHER RESTORED";
  }
  if(!words[0].equals("rain")&&!words[0].equals("snow"))return "WEATHER rain|snow [0..1], status, restore";
  float intensity=words.length>1?Float.parseFloat(words[1]):.35f;if(!Float.isFinite(intensity)||intensity<0||intensity>1)return "INVALID WEATHER INTENSITY";
  if(!savedWeather){weatherRain=rain;weatherSnow=snow;rainWasActive=rain.bKh();rainWasIntensity=((Float)rain.C(2)).floatValue();snowWasActive=snow.ayi();snowWasIntensity=snow.ayj();savedWeather=true;}
  if(words[0].equals("rain")){snow.gy(false);snow.ayf();rain.iq(intensity);rain.mt(true);rain.ayf();}
  else{rain.mt(false);rain.ayf();snow.fo(intensity);snow.gy(true);snow.ayf();}
  return "ORIGINAL WEATHER "+words[0]+" intensity="+intensity;
 }

 public static String command(String command) {
  kwk k=amh.aHw==null?null:amh.aHw.aHN;if(k==null)return "NO PLAYER";
  String[] arg=command.split(" ",2);String verb=arg[0],match=arg.length>1?arg[1].toLowerCase(java.util.Locale.ROOT):"";
  StringBuilder out=new StringBuilder();
  if(verb.equals("weather"))return weather(arg.length>1?arg[1]:"status");
  if(verb.equals("tutorialclose")){bcs gui=amh.aHw.cM();try{java.lang.reflect.Field tutorial=bcs.class.getDeclaredField("bBk");tutorial.setAccessible(true);if(tutorial.get(gui)==null)return "NO TUTORIAL WINDOW";new clg(gui).w();return "ORIGINAL TUTORIAL CLOSE CALLBACK";}catch(ReflectiveOperationException error){throw new RuntimeException(error);}}
  if(verb.equals("stats"))return k.rx()+" health="+k.chA()+"/"+k.Fj()+" stamina="+k.chB()+"/"+k.chC()+" mana="+k.chD()+"/"+k.chE()+" access="+hip.acL;
  if(verb.equals("releaseprobe")||verb.equals("releasepress")){
   try{maa mover=DfAim.mover();java.lang.reflect.Field owner=maa.class.getDeclaredField("dCK");owner.setAccessible(true);jhk handler=(jhk)owner.get(mover);
    java.lang.reflect.Field release=jhk.class.getDeclaredField("hui"),expiry=jhk.class.getDeclaredField("huh");release.setAccessible(true);expiry.setAccessible(true);
    double now=handler.getMessageDelegator().yx().TotalTime;
    String before="RELEASE state="+handler.bPU()+" now="+now+" eligible="+release.getDouble(handler)+" expiry="+expiry.getDouble(handler)+" wait="+(release.getDouble(handler)-now);
    if(verb.equals("releasepress")){java.lang.reflect.Method action=jhk.class.getDeclaredMethod("K",int.class,boolean.class);action.setAccessible(true);action.invoke(handler,crm.dWV,true);action.invoke(handler,crm.dWV,false);return before+" ORIGINAL a_Move_Up PRESS/RELEASE";}
    return before;
   }catch(ReflectiveOperationException error){throw new RuntimeException(error);}
  }
  if(verb.equals("world")){for(Object space:new ArrayList(jej.gcl.yw().values()))if(space instanceof guv)for(Object value:new ArrayList(((guv)space).bky()))if(value instanceof bdf){bdf body=(bdf)value;String name=body.FileName;if(name!=null&&name.toLowerCase(java.util.Locale.ROOT).contains(match))out.append(body.getGUID()).append(' ').append(name).append(' ').append(body.getPosition()).append('\n');}return out.toString();}

  if(verb.equals("modulecompat")){return "ORIGINAL MODULE MANAGER LOADED FROM "+jtq.class.getProtectionDomain().getCodeSource().getLocation();}
  if(verb.equals("refreshresourcetype")){bdf body=DfAim.mover().dy().bu();try{java.lang.reflect.Method original=bdf.class.getDeclaredMethod("JE");original.setAccessible(true);original.invoke(body);return "ORIGINAL RESOURCE TYPE REFRESH object="+body.getGUID()+" type="+body.br();}catch(ReflectiveOperationException error){throw new RuntimeException(error);}}
  if(verb.equals("particleatoms")){for(Object space:new ArrayList(jej.gcl.yw().values()))if(space instanceof guv)for(Object value:new ArrayList(((guv)space).bky()))if(value instanceof spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectParticleAtom){spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectParticleAtom atom=(spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectParticleAtom)value;out.append(atom.getGUID()).append(" response=").append(atom.canAtomBeRemoved()).append(" assembled=").append(atom.isResourceAssembledOK()).append(" texture=").append(atom.getTextureName()).append(" pos=").append(atom.getParticlePosition()).append('\n');}return out.length()==0?"NO PARTICLE ATOMS":out.toString();}
  if(verb.equals("traceatoms")){for(Object space:new ArrayList(jej.gcl.yw().values()))if(space instanceof guv)for(Object value:new ArrayList(((guv)space).bky()))if(value instanceof spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectTracerAtom){spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectTracerAtom atom=(spenefett.gamelogic.framework.object.specialeffect.atoms.SFSpecialEffectTracerAtom)value;out.append(atom.getGUID()).append(" target=").append(atom.getTracerTargetObjectGUID()).append(" response=").append(atom.canAtomBeRemoved()).append(" assembled=").append(atom.isResourceAssembledOK()).append('\n');}return out.length()==0?"NO TRACER ATOMS":out.toString();}
  if(verb.equals("chat")){amh.aHw.d(arg[1],null,"");return "CHAT "+arg[1];}
  if(verb.equals("move")){maa mover=DfAim.mover();if(mover==null||mover.dy()==null)return "NO MOVER";imb input=mover.bPX();Arrays.fill(input.aYJ,false);input.iVZ=false;int index=match.equals("forward")?0:match.equals("back")?1:match.equals("left")?2:match.equals("right")?3:match.equals("up")?4:match.equals("down")?5:-1;if(index>=0)input.aYJ[index]=true;return "MOVE "+match+" body="+mover.dy().bu().getPosition();}
  if(verb.equals("water")){maa mover=DfAim.mover();if(mover==null||mover.dy()==null)return "NO MOVER";try{java.lang.reflect.Field field=cqu.class.getDeclaredField("dTH");field.setAccessible(true);azt state=(azt)field.get(mover.dy().aqK());return state==null?"NO PHYSICS STATE":"WATER state="+state.brS+" resource="+state.brT+" rest="+state.brQ+" stable="+state.brR+" body="+mover.dy().bu().getPosition();}catch(Exception error){throw new RuntimeException(error);}}
  if(verb.equals("sfxon")){String[] selection=arg[1].split("\\|",2);if(selection.length!=2)return "SFXON effect|mesh-name";int type=lut.Q(selection[0]);if(type<=0)return "UNKNOWN SFX";bdf target=null;for(Object space:new ArrayList(jej.gcl.yw().values()))if(space instanceof guv)for(Object value:new ArrayList(((guv)space).bky()))if(value instanceof bdf){bdf object=(bdf)value;if(object.FileName!=null&&object.FileName.toLowerCase(java.util.Locale.ROOT).contains(selection[1].toLowerCase(java.util.Locale.ROOT))){if(target!=null)return "AMBIGUOUS SFX TARGET";target=object;}}if(target==null)return "NO SFX TARGET";bdf body=DfAim.mover().dy().bu();gmp effect=(gmp)body.getMessageDelegator().a(13057,body.getGUID(),bvd.cZb);effect.setSpecialEffectType(type);effect.setTargetObjectGUID(target.getGUID());effect.setTargetPosition(target.getPosition());effect.setSourceObjectGUID(body.getGUID());effect.setSourcePosition(body.getPosition());effect.kt(true);body.getMessageDelegator().w(effect);return "LOCAL ORIGINAL SFX "+selection[0]+" target="+target.getGUID()+" mesh="+target.FileName;}
  if(verb.equals("sfx")){int type=lut.Q(arg[1]);if(type<=0)return "UNKNOWN SFX";bdf body=DfAim.mover().dy().bu();gmp effect=(gmp)body.getMessageDelegator().a(13057,body.getGUID(),bvd.cZb);effect.setSpecialEffectType(type);effect.setTargetObjectGUID(body.getGUID());effect.setTargetPosition(body.getPosition());effect.setSourceObjectGUID(body.getGUID());effect.setSourcePosition(body.getPosition());effect.kt(true);body.getMessageDelegator().w(effect);return "LOCAL SFX "+arg[1]+" on "+body.getGUID();}
  if(verb.equals("splat")){kdq manager=spenefett.gamelogic.framework.object.specialeffect.effects.SFSpecialEffect.getSpecialEffectSplatterManager();if(manager==null)return "NO SPLAT MANAGER";bdf body=DfAim.mover().dy().bu();manager.j(body.getPosition(),2.0F);return "ORIGINAL SPLAT at "+body.getPosition();}
  if(verb.equals("draw")){DfUiWeaponChain.requestDraw(k,false);return "DRAW";}
  if(verb.equals("view")){lit camera=DfAim.cameraManager();if(camera==null)return "NO CAMERA";camera.a(match.equals("first")?spenefett.input.gamelogic.SFCameraManager$CameraControllerTypes.FIRST_PERSON:spenefett.input.gamelogic.SFCameraManager$CameraControllerTypes.THIRD_PERSON);return "VIEW "+match;}
  if(verb.equals("cameracrouch")){lit camera=DfAim.cameraManager();if(camera==null)return "NO CAMERA";camera.oO(match.equals("on"));return "ORIGINAL CAMERA CROUCH "+match;}
  if(verb.equals("zoom")){lit camera=DfAim.cameraManager();if(camera==null)return "NO CAMERA";float delta=Float.parseFloat(arg[1]);camera.jX(delta);return "ORIGINAL CAMERA ZOOM "+delta;}
  if(verb.equals("camera")){lit camera=DfAim.cameraManager();return camera==null?"NO CAMERA":"CAMERA "+camera.getCameraPosition()+" rotation="+camera.bgT()+" body="+DfAim.mover().dy().bu().getPosition();}
  if(verb.equals("lookpitch")){lit camera=DfAim.cameraManager();if(camera==null)return "NO CAMERA";spenefett.util.SFVector3 angles=camera.bgT().bPb();angles.x=Float.parseFloat(arg[1]);camera.X(new jei(angles));return "ORIGINAL CAMERA PITCH "+arg[1];}
  if(verb.equals("look")){lit camera=DfAim.cameraManager();if(camera==null)return "NO CAMERA";camera.X(new jei(new spenefett.util.SFVector3(0,Float.parseFloat(arg[1]),0)));return "ORIGINAL CAMERA YAW "+arg[1];}
  if(verb.equals("trigger")){DfUiAutoTool.trigger(k,match.equals("down"));return "trigger "+match;}
  for(Object value:new ArrayList(k.kNU.arS())){
   if(!(value instanceof lqj)||(verb.equals("items")&&!(value instanceof clk)))continue;lqj o=(lqj)value;int id=inm.Du(o.hWb.Type);
   String name=o instanceof clk?((clk)o).agc().aDl().h():o instanceof gft?hsj.bvK().getName(id):"";
   if(name==null||!name.toLowerCase(java.util.Locale.ROOT).contains(match))continue;
   if(verb.equals("use")){k.m(o);return "USE "+name+" id="+id+" guid="+o.abu;}
   out.append(name).append(" id=").append(id).append(" guid=").append(o.abu);
   if(o instanceof clk)out.append(" attached=").append(((clk)o).Xa()).append(" drawn=").append(((clk)o).Xc());
   if(o instanceof gft)out.append(" level=").append(((gft)o).getLevel());out.append('\n');
  }return out.length()==0?"NO MATCH":out.toString();
 }
}
