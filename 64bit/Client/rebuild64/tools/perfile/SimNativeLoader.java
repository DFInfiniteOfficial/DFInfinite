// The NativeClassLoader copy used by LoaderSim.java (see there). Must be public to serve as java.system.class.loader.
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class SimNativeLoader extends ClassLoader {
    private HashMap<String, Class> Classes = null;
    private ClassLoader Parent = null;
    private static ZipFile jar;
    private static final Set<String> disabled = new HashSet<String>();
    private static boolean disableAll;
    private static File overrideDir;

    public SimNativeLoader(ClassLoader aParent) {
        super(aParent);
        this.Parent = aParent;
        try { jar = new ZipFile(System.getProperty("sim.jar")); } catch (IOException e) { throw new RuntimeException(e); }
        for (String s : System.getProperty("sim.disabled", "").split(",")) if (s.length() > 0) disabled.add(s);
        disableAll = Boolean.getBoolean("sim.disableAll");
        String o = System.getProperty("sim.overrideDir");
        overrideDir = o == null ? null : new File(o);
    }

    /** Stand-in for the native decrypting reader: null when the encrypted file is renamed/absent. */
    private static byte[] loadClassBytes(String name) {
        if (disableAll || disabled.contains(name)) return null;
        if (name.startsWith("java.") || name.startsWith("sun.") || name.equals("LoaderSim")) return null;
        try {
            ZipEntry e = jar.getEntry(name.replace('.', '/') + ".class");
            return e == null ? null : readAll(jar.getInputStream(e));
        } catch (IOException e) { return null; }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[65536]; int k;
        while ((k = in.read(b)) > 0) o.write(b, 0, k);
        in.close();
        return o.toByteArray();
    }

    /** The proposed patch (OverrideNativeClassLoader): a plain class file in the override dir wins. */
    private Class<?> loadClassOverride(String Name) {
        if (overrideDir == null) return null;
        File f = new File(overrideDir, Name.replace('.', '/') + ".class");
        if (!f.isFile()) return null;
        try {
            byte[] d = readAll(new FileInputStream(f));
            return this.defineClass(Name, d, 0, d.length);
        } catch (IOException e) { return null; }
    }

    private Class<?> loadClassNative(String Name) {
        byte[] ClassData = loadClassBytes(Name);
        Class<?> C = null;
        if (ClassData != null) C = this.defineClass(Name, ClassData, 0, ClassData.length);
        return C;
    }

    @Override
    protected synchronized Class<?> loadClass(String name, boolean Resolve) throws ClassNotFoundException {
        Class<?> C = null;
        if (this.Classes != null) C = this.Classes.get(name);
        if (C == null) {
            C = this.loadClassOverride(name);
            if (C == null) C = this.loadClassNative(name);
            if (this.Classes == null) this.Classes = new HashMap();
            this.Classes.put(name, C);
        }
        if (C == null) {
            C = this.Parent.loadClass(name);
            if (this.Classes == null) this.Classes = new HashMap();
            this.Classes.put(name, C);
        }
        if (C == null) throw new ClassNotFoundException();
        if (Resolve) this.resolveClass(C);
        return C;
    }
}
