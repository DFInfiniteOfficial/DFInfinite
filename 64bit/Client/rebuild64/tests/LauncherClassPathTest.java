import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
/**
 * Class-resolution check of the launcher classpath (tools/launch_client64.ps1 -ClassPathOnly), without starting the game:
 * each argument "class=location" requires that the class is loaded from that classpath entry and that every class its
 * constant pool names resolves on the same classpath. Without -OverrideUi this catches a gze that needs override_ui
 * classes (DfUiGuiModeKeys, DfUiDowned, DfTextFocus, DfHoldAttack) being put ahead of the original JAR.
 */
public final class LauncherClassPathTest {
    public static void main(String[] args) throws Exception {
        if(args.length==0)throw new IllegalArgumentException("usage: LauncherClassPathTest class=location ...");
        ClassLoader loader=LauncherClassPathTest.class.getClassLoader();
        for(String arg:args){
            int eq=arg.indexOf('=');
            String name=arg.substring(0,eq);File expected=new File(arg.substring(eq+1)).getCanonicalFile();
            Class<?> c=Class.forName(name,false,loader);
            File actual=new File(c.getProtectionDomain().getCodeSource().getLocation().toURI()).getCanonicalFile();
            if(!actual.equals(expected))throw new AssertionError(name+" loaded from "+actual+", expected "+expected);
            List<String> missing=new ArrayList<String>();int checked=0;
            for(String ref:classRefs(loader,name)){
                String n=ref;
                while(n.startsWith("["))n=n.substring(1);
                if(n.length()==1)continue;                              // primitive array
                if(n.startsWith("L")&&n.endsWith(";"))n=n.substring(1,n.length()-1);
                try{Class.forName(n.replace('/','.'),false,loader);++checked;}
                catch(ClassNotFoundException e){missing.add(n);}
                catch(LinkageError e){missing.add(n+" ("+e+")");}
            }
            if(!missing.isEmpty())throw new AssertionError(name+" from "+actual+" references classes missing from the classpath: "+missing);
            System.out.println("PASS "+name+" from "+actual+": "+checked+" referenced classes resolve");
        }
    }
    static List<String> classRefs(ClassLoader loader,String name)throws Exception{
        InputStream in=loader.getResourceAsStream(name.replace('.','/')+".class");
        if(in==null)throw new AssertionError("no class file for "+name);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buf=new byte[8192];int n;
        try{while((n=in.read(buf))>0)bytes.write(buf,0,n);}finally{in.close();}
        DataInputStream d=new DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()));
        if(d.readInt()!=0xCAFEBABE)throw new AssertionError("not a class file: "+name);
        d.readUnsignedShort();d.readUnsignedShort();
        int count=d.readUnsignedShort();String[] utf=new String[count];List<Integer> classes=new ArrayList<Integer>();
        for(int i=1;i<count;++i){
            int tag=d.readUnsignedByte();
            switch(tag){
            case 1:utf[i]=d.readUTF();break;
            case 7:classes.add(d.readUnsignedShort());break;
            case 8:case 16:case 19:case 20:d.readUnsignedShort();break;
            case 15:d.readUnsignedByte();d.readUnsignedShort();break;
            case 3:case 4:case 9:case 10:case 11:case 12:case 17:case 18:d.readInt();break;
            case 5:case 6:d.readLong();++i;break;
            default:throw new AssertionError("constant tag "+tag+" in "+name);
            }
        }
        List<String> out=new ArrayList<String>();for(int k:classes)out.add(utf[k]);
        return out;
    }
}
