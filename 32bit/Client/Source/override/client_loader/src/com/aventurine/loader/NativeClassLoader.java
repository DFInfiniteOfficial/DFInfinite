/*
 * PROPOSED client-side override loader (not installed anywhere; see Source/notes/java_override_pipeline.md).
 *
 * This is the game's own com.aventurine.loader.NativeClassLoader (CFR, Source/java_loader) with ONE addition:
 * when the system property df.override names a directory, a plain class file found there
 * (<dir>/<pkg>/<Name>.class) is defined by THIS loader before the encrypted copy is asked for.
 * Without the property the behaviour is byte-for-byte the original one.
 *
 * Why it is needed: the documented "rename <name>.class to .off and put Source\override on the inner class
 * path" route makes the PARENT (application) loader define the override class, and that loader cannot see
 * the encrypted classes, so the override fails with NoClassDefFoundError on its superclass (or, with the jar
 * also on the class path, splits the game into two copies of every class it touches). Defining the override
 * here keeps it in the game's own class namespace. Simulated headless in Server/tools/perfile/LoaderSim.java.
 *
 * Build (from 32bit/Client): javac -source 1.6 -target 1.6 -bootclasspath Game/jre/lib/rt.jar
 *              -d Source/override/client_loader/classes Source/override/client_loader/src/com/aventurine/loader/NativeClassLoader.java
 */
package com.aventurine.loader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;

public class NativeClassLoader
extends ClassLoader {
    private static final boolean NativeLoadExternal = true;
    private HashMap<String, Class> Classes = null;
    private ClassLoader Parent = null;
    public static ClassLoader Instance = NativeClassLoader.class.getClassLoader();
    private static Class HashMapClass = null;
    private static final File OverrideDir = overrideDir();

    public NativeClassLoader(ClassLoader aParent) {
        super(aParent);
        System.loadLibrary("SFMiddleWare");
        Instance = this;
        this.Parent = aParent;
    }

    private static native byte[] loadClassBytes(String var0);

    public NativeClassLoader() {
        this(NativeClassLoader.class.getClassLoader());
    }

    private static File overrideDir() {
        String d = System.getProperty("df.override");
        if (d == null || d.length() == 0) return null;
        File f = new File(d);
        if (!f.isDirectory()) return null;
        System.out.println("NativeClassLoader: class override directory " + f.getAbsolutePath());
        return f;
    }

    private Class<?> loadClassOverride(String Name) {
        if (OverrideDir == null) return null;
        File f = new File(OverrideDir, Name.replace('.', '/') + ".class");
        if (!f.isFile()) return null;
        try {
            InputStream in = new FileInputStream(f);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            int k;
            while ((k = in.read(b)) > 0) o.write(b, 0, k);
            in.close();
            byte[] d = o.toByteArray();
            System.out.println("NativeClassLoader: OVERRIDE " + Name + " <- " + f.getPath());
            return this.defineClass(Name, d, 0, d.length);
        } catch (IOException e) {
            return null;
        }
    }

    private Class<?> loadClassNative(String Name) {
        byte[] ClassData = NativeClassLoader.loadClassBytes(Name);
        Class<?> C = null;
        if (ClassData != null) {
            C = this.defineClass(Name, ClassData, 0, ClassData.length);
        }
        return C;
    }

    @Override
    protected synchronized Class<?> loadClass(String name, boolean Resolve) throws ClassNotFoundException {
        Class<?> C = null;
        if (this.Classes != null) {
            C = this.Classes.get(name);
        }
        if (C == null) {
            C = this.loadClassOverride(name);
            if (C == null) {
                C = this.loadClassNative(name);
            }
            if (this.Classes == null) {
                this.Classes = new HashMap();
            }
            this.Classes.put(name, C);
        }
        if (C == null) {
            C = this.Parent.loadClass(name);
            if (this.Classes == null) {
                this.Classes = new HashMap();
            }
            this.Classes.put(name, C);
        }
        if (C == null) {
            throw new ClassNotFoundException();
        }
        if (Resolve) {
            this.resolveClass(C);
        }
        return C;
    }
}
