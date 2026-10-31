import java.util.*;
import com.sun.jdi.*;
import com.sun.jdi.connect.AttachingConnector;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.event.*;
import com.sun.jdi.request.*;
/** Loopback-only QA debugger. Game-loaded commands have no debugger dependencies. */
public final class CombatClientControl {
 public static void main(String[] args)throws Exception{
  AttachingConnector connector=null;for(AttachingConnector c:Bootstrap.virtualMachineManager().attachingConnectors())if(c.name().equals("com.sun.jdi.SocketAttach"))connector=c;
  Map<String,Connector.Argument> options=connector.defaultArguments();options.get("hostname").setValue("127.0.0.1");options.get("port").setValue("8787");
  VirtualMachine vm=connector.attach(options);EventSet stopped=null;boolean traceQuit=args[0].equals("tracequit");
  try{
   if(args[0].equals("stack")){vm.suspend();try{for(ThreadReference t:vm.allThreads()){System.out.println(t.name());if(t.isSuspended())for(StackFrame f:t.frames(0,Math.min(5,t.frameCount())))System.out.println("  "+f.location());}}finally{vm.resume();}return;}
   List<ReferenceType> types=new ArrayList<ReferenceType>();for(ReferenceType t:vm.allClasses())if(t.name().endsWith(".SFExecutionStub"))types.add(t);if(types.isEmpty())throw new Exception("Execution stub not loaded");
   Method poll=types.get(0).methodsByName("tick").get(0);BreakpointRequest bp=vm.eventRequestManager().createBreakpointRequest(poll.location());bp.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);bp.enable();
   long end=System.currentTimeMillis()+15000;ThreadReference thread=null;
   while(System.currentTimeMillis()<end&&thread==null){EventSet set=vm.eventQueue().remove(1000);if(set==null)continue;for(Event e:set)if(e instanceof BreakpointEvent){thread=((BreakpointEvent)e).thread();stopped=set;}if(thread==null)set.resume();}
   bp.disable();if(thread==null)throw new Exception("GUI poll timeout");
   if(args[0].equals("installreleasefix")){
    List<ReferenceType> routers=vm.classesByName("gze");if(routers.size()!=1)throw new Exception("Expected one original GUI input router");
    vm.redefineClasses(Collections.<ReferenceType,byte[]>singletonMap(routers.get(0),java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(System.getProperty("df64.port"),"out/java_compat_ui/gze.class"))));
    System.out.println("INSTALLED DOWNED-ONLY GUI JUMP ROUTER FIX");return;
   }
   if(args[0].equals("guispace")||args[0].equals("guireleasepolicy")){
    ClassType router=(ClassType)vm.classesByName("gze").get(0);List<ObjectReference> instances=router.instances(2);
    if(instances.size()!=1)throw new Exception("Expected one live GUI input router");
    if(args[0].equals("guireleasepolicy")){
     ObjectReference instance=instances.get(0);Method eligible=router.concreteMethodByName("ym","(I)Z");
     Value normal=instance.invokeMethod(thread,eligible,Arrays.<Value>asList(vm.mirrorOf(57)),0);
     Field typing=router.fieldByName("cDK");Value saved=instance.getValue(typing);
     try{instance.setValue(typing,vm.mirrorOf(true));Value text=instance.invokeMethod(thread,eligible,Arrays.<Value>asList(vm.mirrorOf(57)),0);System.out.println("GUI JUMP eligibility="+normal+" while-text-focused="+text);}
     finally{instance.setValue(typing,saved);}return;
    }
    ClassType event=(ClassType)vm.classesByName("ami").get(0);
    for(boolean down:new boolean[]{true,false}){
     List<Value> values=Arrays.<Value>asList(vm.mirrorOf(down?256:257),vm.mirrorOf(32),vm.mirrorOf((57<<16)|1|(down?0:0xc0000000)),vm.mirrorOf(0),vm.mirrorOf(0));
     ObjectReference key=event.newInstance(thread,event.concreteMethodByName("<init>","(IIIII)V"),values,0);
     Value handled=instances.get(0).invokeMethod(thread,router.concreteMethodByName("c","(Lami;)Z"),Arrays.<Value>asList(key),0);
     System.out.println("ORIGINAL GUI SPACE scan57 "+(down?"DOWN":"UP")+" handled="+handled);
    }
    return;
   }
   ClassType javaClass=(ClassType)vm.classesByName("java.lang.Class").get(0);
   ClassType loaders=(ClassType)vm.classesByName("java.lang.ClassLoader").get(0);Value loader=loaders.invokeMethod(thread,loaders.concreteMethodByName("getSystemClassLoader","()Ljava/lang/ClassLoader;"),Collections.<Value>emptyList(),0);
   ClassObjectReference loaded=(ClassObjectReference)javaClass.invokeMethod(thread,javaClass.concreteMethodByName("forName","(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;"),Arrays.<Value>asList(vm.mirrorOf("CombatClientCommands"),vm.mirrorOf(true),loader),0);
   ClassType helper=(ClassType)loaded.reflectedType();
   vm.redefineClasses(Collections.<ReferenceType,byte[]>singletonMap(helper,java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(System.getProperty("df64.port"),"out/java_launcher/CombatClientCommands.class"))));
   ExceptionRequest shutdownExceptions=null;
   if(traceQuit){shutdownExceptions=vm.eventRequestManager().createExceptionRequest(null,true,true);shutdownExceptions.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);shutdownExceptions.enable();}
   Value result=helper.invokeMethod(thread,helper.concreteMethodByName("command","(Ljava/lang/String;)Ljava/lang/String;"),Arrays.<Value>asList(vm.mirrorOf(traceQuit?"chat quit":args[0])),0);
   System.out.println(((StringReference)result).value());
   if(traceQuit){stopped.resume();stopped=null;int concurrentFailures=0;long deadline=System.currentTimeMillis()+15000;try{while(System.currentTimeMillis()<deadline){EventSet events=vm.eventQueue().remove(1000);if(events==null)continue;try{for(Event event:events)if(event instanceof ExceptionEvent){ExceptionEvent failure=(ExceptionEvent)event;if(failure.exception().referenceType().name().equals("java.util.ConcurrentModificationException")){concurrentFailures++;System.out.println("SHUTDOWN EXCEPTION "+failure.location()+" caught="+failure.catchLocation());ThreadReference owner=failure.thread();for(StackFrame frame:owner.frames(0,Math.min(24,owner.frameCount())))System.out.println("  "+frame.location());}}}finally{events.resume();}}}catch(RuntimeException normal){if(!normal.getClass().getName().equals("com.sun.jdi.VMDisconnectedException"))throw normal;System.out.println("PRIVATE CLIENT DISCONNECTED AFTER NORMAL QUIT");}System.out.println("CONCURRENT MODIFICATION EXCEPTIONS="+concurrentFailures);}

  }finally{if(stopped!=null)stopped.resume();try{vm.dispose();}catch(RuntimeException normal){if(!traceQuit||!normal.getClass().getName().equals("com.sun.jdi.VMDisconnectedException"))throw normal;}}
 }
}
