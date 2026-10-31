package dfhost.services;
import java.util.List;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;
/** Headless regression for the observed elevated Alfar false hit. No sockets or client. */
public final class DiscCollisionTest {
    private static int checks;
    private static void check(boolean ok, String label) { checks++; if (!ok) throw new AssertionError(label); System.out.println("PASS " + label); }
    public static void main(String[] args) {
        NativeServices s = new NativeServices(new NativeServices.Sink() { public void response(Object o) {} public void resource(Object o) {} public void ai(Object o) {} }, NativeServices.DATA_ROOT, false);
        SFGUID target = new SFGUID(300,50001,10024);
        s.sensors.objectCreated(target,target,target,6912,new SFVector3(-4277.875f,236.781754f,2141.549805f));
        s.sensors.objectModel(target,"animations/alfar_m.xml");
        Object request = Refl.newInstance("lou"); Refl.set(request,"ada",new SFGUID(300,50000,12000));
        Refl.set(request,"lpx",new SFVector3(-4277.374023f,234.7635f,2143.086182f));
        Refl.set(request,"lpy",new SFVector3(-.501f,0,-1.536377f)); Refl.set(request,"dvV",new SFVector3(0,1,0));
        Refl.set(request,"dpc",2.0742986f); Refl.set(request,"liF",1.0471976f); Refl.set(request,"lpz",10); Refl.set(request,"glW",30);
        DiscService disc = new DiscService(s);
        check(disc.cast(request).isEmpty(),"recorded elevated Alfar misses");
        s.sensors.objectCreated(target,target,target,6912,new SFVector3(-4277.875f,233.209427f,2141.549805f));
        List<DiscService.Hit> hits = disc.cast(request);
        check(hits.size()==1 && hits.get(0).engine.equals(target),"grounded authored Alfar hit, deduplicated across rays");
        check(hits.get(0).position.y==233.209427f,"reply reports body origin");
        Refl.set(request,"eiK",new SFGUID[]{target});check(disc.cast(request).isEmpty(),"ignored body cannot be hit"); Refl.set(request,"eiK",null);
        Refl.set(request,"lpy",new SFVector3(.501f,0,1.536377f));check(disc.cast(request).isEmpty(),"body behind attacker misses");
        Refl.set(request,"lpy",new SFVector3(-.501f,0,-1.536377f));Refl.set(request,"dpc",.5f);check(disc.cast(request).isEmpty(),"short weapon misses");
        Refl.set(request,"dpc",2.0742986f); Refl.set(request,"glW",0x40);check(disc.cast(request).isEmpty(),"physics mask excludes character"); Refl.set(request,"glW",30);
        Refl.set(request,"lpz",1);check(disc.cast(request).isEmpty(),"invalid ray count replies empty");
        System.out.println(checks + " disc collision checks passed"); System.exit(0);
    }
}
