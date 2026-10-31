package df64;
import spenefett.util.jni.SFJNStub;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

public final class ResourceBoundaryTest {
    private static int checks;
    private static void check(boolean ok,String why) {if(!ok)throw new AssertionError(why);checks++;}
    public static void run() throws Exception {
        System.load(System.getProperty("df64.root")+"\\rebuild64\\out\\native\\Release\\SFResourceBridge64.dll");
        final SFJNStub bridge=new SFJNStub();
        check(SFJNStub.class.getProtectionDomain().getCodeSource().getLocation().toString().endsWith("Build/All/test1048.jar"),"original game class");
        check(!bridge.fileExists(null) && bridge.readFile(null)==null,"native null contract");
        check(bridge.fileNameToID(null)==-1 && bridge.idToFileName(-1)==null,"native missing-ID contract");
        check(bridge.fileNameToID("xml/does_not_exist_64.xml")==-1,"unknown name");
        check(bridge.readFile("xml/does_not_exist_64.xml")==null,"missing file returns null");
        final String resource="xml/building/human/keep_new/human_keep_new_stair_01.xml";
        check(bridge.fileNameToID(resource)==66452,"actual archive file ID");
        check(resource.equals(bridge.idToFileName(66452)),"reverse ID");
        check(bridge.fileNameToID(resource.toUpperCase(java.util.Locale.ROOT).replace("/","\\\\"))==66452,"case and duplicate separator normalization");
        final byte[] expected=Files.readAllBytes(Paths.get(System.getProperty("df64.root"),"data","dev","dfdata",resource));
        check(bridge.fileExists(resource) && Arrays.equals(expected,bridge.readFile(resource)),"exact original asset bytes");
        for(String bad:new String[]{"../x","xml/../../x","C:/x","/x","xml/./x","xml/a\u0000b"}) {
            try {bridge.readFile(bad);throw new AssertionError("accepted unsafe resource name");}
            catch(SecurityException wanted) {checks++;}
        }
        final AtomicReference<Throwable> failure=new AtomicReference<Throwable>();
        Thread[] workers=new Thread[8];
        for(int i=0;i<workers.length;i++) {
            workers[i]=new Thread(new Runnable(){public void run(){try {
                for(int n=0;n<100;n++) if(bridge.fileNameToID(resource)!=66452 || !Arrays.equals(expected,bridge.readFile(resource))) throw new AssertionError("concurrent resource mismatch");
            }catch(Throwable e){failure.compareAndSet(null,e);}}});workers[i].start();
        }
        for(Thread t:workers)t.join();
        if(failure.get()!=null)throw new AssertionError(failure.get());
        checks+=800;
        System.out.println("PASS "+checks+" resource-boundary assertions; original SFJNStub, x64 DLL, exact bytes and concurrent reads");
    }
}
