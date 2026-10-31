package dfhost.services;

import java.lang.reflect.*;
import java.nio.*;
import java.util.*;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/** Offline regression tests: no host boot, account, world database, or game client. */
public final class MovementTest {
    static int checks, serial;
    static void check(String name, boolean ok) {
        checks++; if (!ok) throw new AssertionError(name);
        System.out.println("ok " + name);
    }
    static final class World implements NativeServices.Sink {
        final List<Object> replies = new ArrayList<Object>();
        final NativeServices s = new NativeServices(this, NativeServices.DATA_ROOT, false);
        public void resource(Object o) { replies.add(o); }
        public void ai(Object o) { replies.add(o); }
        public void response(Object o) { replies.add(o); }
        Object reply(String name) {
            for (Iterator<Object> i = replies.iterator(); i.hasNext();) { Object o = i.next(); if (o.getClass().getName().equals(name)) { i.remove(); return o; } }
            throw new AssertionError("Missing " + name + " in " + replies);
        }
    }
    static Object req(String name, SFGUID target, Object... pairs) {
        Object r = Refl.newInstance(name);
        Refl.set(r, "GUID", new SFGUID(0,0,++serial)); Refl.set(r, "ada", target);
        if (Refl.has(r,"bT")) Refl.set(r,"bT",target);
        for (int i=0;i<pairs.length;i+=2) Refl.set(r,(String)pairs[i],pairs[i+1]);
        return r;
    }
    static byte[] state(SFGUID owner, float x, float z) {
        return dfhost.cluster.ObjectState.encode(owner.getGUID(),owner.getGUID(),100132,new float[]{x,10,z,0,0,0,1});
    }
    public static void main(String[] args) throws Exception {
        Refl.field(Refl.cls("hip"),"ieO").set(null,Integer.valueOf(11));
        flatGround();
        if (args.length > 0 && args[0].equals("ai")) {
            authority(); System.out.println("AI AUTHORITY TEST PASSED: " + checks + " checks"); return;
        }
        replicas();
        walking();
        System.out.println("MOVEMENT TEST PASSED: " + checks + " checks");
    }
    static void authority() {
        check("authority test runs with AI node identity",NativeServices.OWN_NODE==400);
        World ai=new World();SFGUID engine=new SFGUID(400,1102002,10003), echo=new SFGUID(300,1102002,10003);
        ai.s.sensors.objectCreated(engine,engine,null,102121,new SFVector3(20,10,0));
        ai.s.sensors.objectMovedRemote(echo.getGUID(),10,10,0,0,0,0,1);
        check("delayed GL echo cannot rewind AI-owned monster",ai.s.sensors.find(engine).x==20);
        ai.s.sensors.objectStateRemote(echo.getGUID(),state(echo,9,0));
        check("GL metadata cannot overwrite AI-owned monster",ai.s.sensors.find(engine).x==20 && ai.s.sensors.objectCount()==1);
        SFGUID player=new SFGUID(300,50000,10024);
        ai.s.sensors.objectStateRemote(player.getGUID(),state(player,3,0));
        ai.s.sensors.objectMovedRemote(player.getGUID(),4,10,0,0,0,0,1);
        check("GL movement still updates a replicated player",ai.s.sensors.find(player).x==4);
        SFGUID ownPlayer=new SFGUID(400,50000,10024);
        ai.s.sensors.objectCreated(ownPlayer,ownPlayer,null,100132,new SFVector3(4,10,0));
        check("local subscriber assembly replaces shadow without duplicates",ai.s.sensors.find(player)==null && ai.s.sensors.find(ownPlayer)!=null && ai.s.sensors.objectCount()==2);
        // [monster combat polish 2026-10-21] the locally assembled copy of a PLAYER keeps following the GL's moves
        ai.s.sensors.objectMovedRemote(player.getGUID(),7,10,2,0,0,0,1);
        check("GL movement updates the AI's locally assembled player copy",ai.s.sensors.find(ownPlayer).x==7 && ai.s.sensors.find(ownPlayer).z==2);
        ai.s.sensors.objectMovedRemote(echo.getGUID(),11,10,0,0,0,0,1);
        check("...while the AI-owned monster still ignores the GL echo",ai.s.sensors.find(engine).x==20);
    }
    static void flatGround() throws Exception {
        ByteBuffer b=ByteBuffer.allocate(300).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(1).put((byte)0xc5).put((byte)12).put((byte)0).putInt(1);
        for(float f:new float[]{-100,10,-100,100,10,100}) b.putFloat(f);
        b.putInt(0).putInt(2).putInt(2).putInt(0).putInt(3).putInt(6);
        for(int i:new int[]{0,1,2,0,2,3})b.putInt(i);
        b.putInt(4);
        for(float f:new float[]{-100,10,-100,100,10,-100,100,10,100,-100,10,100})b.putFloat(f);
        b.putInt(6); for(int i:new int[]{-1,-1,3,0,-1,-1})b.putInt(i);
        b.flip();
        Constructor<NavMesh> c=NavMesh.class.getDeclaredConstructor(String.class,ByteBuffer.class);c.setAccessible(true);
        NavMesh mesh=c.newInstance("test-plane",b);
        Field f=Ground.class.getDeclaredField("meshes");f.setAccessible(true);f.set(null,Arrays.asList(mesh));
        check("test ground uses real navmesh ray intersection", Ground.heightAt(0,0,12,4)==10f);
    }
    static void replicas() {
        World ai=new World(); SFGUID player=new SFGUID(300,50000,10024), spawn=new SFGUID(400,15066,77);
        Object sphere=req("fkv",spawn,"ab",SFGUID.DUMMY_GUID,"awP",true,"ggh",new SFVector3(0,10,0),"wC",20f,"wB",0.1f,"wD",true,"wE",true);
        ai.s.handle(sphere);ai.reply("fwe");
        ai.s.sensors.objectStateRemote(player.getGUID(),state(player,1,0)); ai.s.sensors.tick(1);
        Object enter=ai.reply("kqf");
        check("new player reaches AI spawn sensor with GL owner", ((SFGUID[])Refl.get(enter,"kGC"))[0].equals(player));
        check("player classification resource type survives wire", ((int[])Refl.get(enter,"egv"))[0]==100132);
        check("remote replica is not reflected in snapshot",ai.s.sensors.snapshotFeed(Long.MAX_VALUE).isEmpty());
        ai.s.sensors.objectMovedRemote(player.getGUID(),50,10,0,0,0,0,1);ai.s.sensors.tick(1.2);
        check("moving out reports player left",((SFGUID[])Refl.get(ai.reply("kqf"),"kGE"))[0].equals(player));
        ai.s.sensors.objectStateRemote(player.getGUID(),state(player,2,0));ai.s.sensors.tick(1.4);ai.reply("kqf");
        ai.s.sensors.objectStateRemote(player.getGUID(),new byte[0]);ai.s.sensors.tick(1.6);
        check("logout removes AI target",((SFGUID[])Refl.get(ai.reply("kqf"),"kGE")).length==1 && ai.s.sensors.objectCount()==0);
        ai.s.sensors.objectStateRemote(player.getGUID(),state(player,3,0));
        ai.s.sensors.find(player).remoteSeenNs=System.nanoTime()-11000000000L;ai.s.sensors.tick(2);
        check("lost connection expires remote target",ai.s.sensors.find(player)==null);
        SFGUID engine=new SFGUID(400,1102000,10003), local=new SFGUID(NativeServices.OWN_NODE,1102000,10003);
        ai.s.sensors.objectCreated(local,local,null,102121,new SFVector3(0,10,0));
        ai.s.sensors.objectStateRemote(engine.getGUID(),state(engine,5,0));
        check("AI snapshot repairs a late GL mesh without duplicate",ai.s.sensors.objectCount()==1 && ai.s.sensors.find(local).x==5);
        ai.s.sensors.objectStateRemote(engine.getGUID(),new byte[0]);
        check("remote removal cannot delete a local mesh",ai.s.sensors.find(local)!=null);
        ai.s.sensors.objectMoved(local,6,10,0);
        List<Object[]> echoed=ai.s.sensors.testDrainFeed();
        check("GL Java copy does not echo AI motion back",echoed==null || echoed.isEmpty());
        ai.s.sensors.objectCreated(player,player,null,100132,new SFVector3(1,10,0));
        ai.s.sensors.objectMoved(player,2,10,0);
        ai.s.sensors.tick(3); // no router: pending movement must survive
        check("no peer does not discard pending move",ai.s.sensors.testDrainFeed().size()==1);
    }
    static void walking() throws Exception {
        World world=new World(); SFGUID engine=new SFGUID(400,1102001,10003), ctrl=new SFGUID(400,1102001,1000004);
        world.s.sensors.objectCreated(engine,engine,null,102121,new SFVector3(0,10,0));
        Object create=req("kzf",ctrl,"kQO",1,"V",true,"awP",true);world.s.handle(create);
        Object receipt=world.reply("cdg");
        check("walk create returns native physics response",((spenefett.response.SFResponseBase)receipt).azW()==5376 && Refl.getInt(receipt,"cW")==0);
        Object fei=Refl.newInstance("fei",new Class<?>[]{Refl.cls("drx")},new Object[]{null});
        Refl.set(fei,"jie",Refl.get(create,"GUID"));
        fei.getClass().getMethod("receiveResponse",spenefett.response.SFResponseBase.class).invoke(fei,receipt);
        check("real game controller consumes create receipt",(Boolean)fei.getClass().getMethod("bKo").invoke(fei));
        world.s.handle(req("igp",engine,"iQR",8,"iQX",ctrl,"awP",true));
        check("walk attaches to mesh",Refl.getInt(world.reply("cdg"),"cW")==0);
        world.s.handle(req("igp",engine,"iQR",2,"iQS",4f));
        world.s.handle(req("kzf",ctrl,"kQO",8,"kQP",new SFVector3(0,0,-1)));
        world.s.handle(req("ijh",engine,"ab",engine,"dzd",engine,"iTW",1,"awP",true,"aJg",100));
        SFGUID sensor=(SFGUID)Refl.get(world.reply("fwe"),"ckF");
        world.s.sensors.tick(10); world.reply("bcq");
        world.s.sensors.tick(10.1);Object movement=world.reply("bcq");
        // [ai review 2026-10-23, native port] 0.1 s after the PushDir the ramp is 0.1/0.3 (TimeFromZeroToMaxSpeed): 4 m/s x 1/3 x 0.1 s
        check("controller advances at the ramped speed on ground",Math.abs(world.s.sensors.find(engine).z+0.4f/3f)<0.001f && world.s.sensors.find(engine).y==10);
        check("moving report contains increasing physics step",Refl.getInt(movement,"vS")>250 && !Refl.getBool(movement,"vT"));
        Class<?> gte=Refl.cls("gte");
        Class<?> meshType=Refl.cls("spenefett.gamelogic.framework.object.meshobject.SFMeshObjectConstants$MeshTypes");
        Object consumer=Refl.newInstance("igg",new Class<?>[]{meshType},new Object[]{meshType.getEnumConstants()[7]});
        Object capture=Refl.newInstance("MovementConsumerProbe"); Refl.set(consumer,"acg",capture);
        Object manager=Refl.newInstance("blg",new Class<?>[]{gte},new Object[]{consumer});
        Refl.set(manager,"cCR",sensor);Refl.set(manager,"kJu",engine);
        Method consume=manager.getClass().getDeclaredMethod("a",Refl.cls("bcq"));consume.setAccessible(true);consume.invoke(manager,movement);
        Object received=Refl.get(capture,"received");
        check("real blg/igg consumer converts physics report to mq",received!=null && Math.abs(Refl.getInt(received,"vW")/65536f+0.4f/3f)<0.001f);
        streaming(received, meshType);
        world.s.handle(req("kzf",ctrl,"kQO",8,"kQP",new SFVector3()));world.s.sensors.tick(10.2);
        check("zero direction stops with stopped flag",Refl.getBool(world.reply("bcq"),"vT") && Math.abs(world.s.sensors.find(engine).z+0.4f/3f)<0.001f);
        float half=(float)Math.sqrt(0.5);
        world.s.sensors.objectRotated(engine,0,half,0,half);
        world.s.handle(req("kzf",ctrl,"kQO",8,"kQP",new SFVector3(0,0,-1)));world.s.sensors.tick(10.3);world.reply("bcq");
        check("turning rotates forward travel with mesh heading",Math.abs(world.s.sensors.find(engine).x+0.4f/3f)<0.001f && Math.abs(world.s.sensors.find(engine).z+0.4f/3f)<0.001f);
        world.s.handle(req("ijh",engine,"ab",sensor,"iTW",2));world.s.sensors.tick(10.4);
        check("deleted movement sensor is silent",world.replies.isEmpty());
        world.s.handle(req("kzf",ctrl,"kQO",2));
        world.s.handle(req("igp",engine,"iQR",8,"iQX",ctrl,"awP",true));
        check("deleted controller cannot reattach",Refl.getInt(world.reply("cdg"),"cW")==-5);
        Object line=Refl.newInstance("hud");Refl.set(line,"GS",new SFVector3(0,12,0));Refl.set(line,"Direction",new SFVector3(0,-1,0));Refl.set(line,"Length",4f);
        Object lines=Array.newInstance(Refl.cls("hud"),1);Array.set(lines,0,line);
        world.s.handle(req("gmb",engine,"hsC",lines,"hsB",13));
        Object answer=world.reply("cjl");
        check("AI ground probe answered without receipt flag",Array.getLength(Refl.get(answer,"dGO"))==1);
        Refl.set(line,"Direction",new SFVector3(1,0,0));world.s.handle(req("gmb",engine,"hsC",lines,"hsB",13));
        check("clear visibility ray gets nonnull empty hit array",Array.getLength(Refl.get(world.reply("cjl"),"dGO"))==0);
    }

    static void streaming(Object mq, Class<?> meshType) throws Exception {
        final Object[] update=new Object[1];
        Class<?> exv=Refl.cls("exv");
        Object delegator=Proxy.newProxyInstance(exv.getClassLoader(),new Class<?>[]{exv},new InvocationHandler(){
            public Object invoke(Object proxy,Method method,Object[] args) {
                if (method.getName().equals("a") && args!=null && args.length==3 && args[0] instanceof Integer) {
                    Object o=Refl.newInstance("aqz");Refl.set(o,"gO",args[1]);Refl.set(o,"vj",args[2]);return o;
                }
                if(method.getName().equals("w") && args!=null) update[0]=args[0];
                if(method.getReturnType()==boolean.class)return Boolean.FALSE;
                return null;
            }
        });
        Object monster=Refl.newInstance("imz");
        Object mesh=Refl.newInstance("igg",new Class<?>[]{meshType},new Object[]{meshType.getEnumConstants()[7]});
        SFGUID meshGuid=new SFGUID(300,1102001,10003);
        Refl.set(mesh,"GUID",meshGuid);Refl.set(monster,"nH",mesh);
        Object controller=Refl.get(monster,"iYb");
        Refl.set(controller,"GUID",new SFGUID(300,1102001,1000004));Refl.set(controller,"MessageDelegator",delegator);
        Object message=Refl.newInstance("exx");Refl.set(message,"aQa",mq);
        controller.getClass().getMethod("receiveMessage",spenefett.gamelogic.message.SFMessageBase.class).invoke(controller,message);
        check("real monster GL controller emits streaming update",update[0]!=null && Refl.getInt(update[0],"RV")==4);
        check("real GL mesh position follows AI report",Math.abs(((SFVector3)Refl.get(mesh,"Position")).z+0.4f/3f)<0.001f);
        Object stream=Refl.newInstance("ecb");
        stream.getClass().getMethod("a",Refl.cls("cps"),int.class).invoke(stream,update[0],77);
        Object[] ring=(Object[])stream.getClass().getMethod("azX").invoke(stream);
        check("real streaming state ring holds movement for jnw",ring[0]==mq && Refl.getInt(mq,"wb")==77);
    }
}
