package dfhost.terrain;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

/**
 * Reflection bridge to the production reader {@code dfhost.services.NavMesh} (package-private, owned by another
 * agent), so that every generated file is validated and queried by exactly the code the host runs:
 * load (parse to exact length + range checks), validate() (adjacency / tree), locate(), randomPoints(), path(),
 * randomPath(), checkPath(). Nothing in dfhost.services is modified.
 */
public final class Official {
    private final Class<?> cls, hitCls, prCls;
    private final Method load, validate, locate, rayDown, randomPoints, path, randomPath, checkPath, points;
    private final Field triCount, vertCount, bounds, compSize, hitTri, hitY, prSrc, prDst, prXz;

    public Official() throws Exception {
        cls = Class.forName("dfhost.services.NavMesh");
        hitCls = Class.forName("dfhost.services.NavMesh$Hit");
        prCls = Class.forName("dfhost.services.NavMesh$PathResult");
        load = m(cls, "load", File.class);
        validate = m(cls, "validate");
        locate = m(cls, "locate", float.class, float.class, float.class, int.class);
        rayDown = m(cls, "rayDown", float.class, float.class, float.class, float.class);
        randomPoints = m(cls, "randomPoints", float.class, float.class, float.class, float.class, int.class, Random.class);
        path = m(cls, "path", float[].class, float[].class, boolean.class, Random.class);
        randomPath = m(cls, "randomPath", float[].class, boolean.class, Random.class);
        checkPath = m(cls, "checkPath", prCls);
        points = m(prCls, "points");
        triCount = f(cls, "triCount"); vertCount = f(cls, "vertCount"); bounds = f(cls, "bounds"); compSize = f(cls, "compSize");
        hitTri = f(hitCls, "tri"); hitY = f(hitCls, "y");
        prSrc = f(prCls, "src"); prDst = f(prCls, "dst"); prXz = f(prCls, "xz");
    }

    private static Method m(Class<?> c, String name, Class<?>... args) throws Exception {
        Method mm = c.getDeclaredMethod(name, args);
        mm.setAccessible(true);
        return mm;
    }

    private static Field f(Class<?> c, String name) throws Exception {
        Field ff = c.getDeclaredField(name);
        ff.setAccessible(true);
        return ff;
    }

    private static RuntimeException wrap(Throwable t) {
        if (t instanceof java.lang.reflect.InvocationTargetException) t = t.getCause();
        if (t instanceof RuntimeException) return (RuntimeException) t;
        return new RuntimeException(t);
    }

    /** Parses the file with the production loader; throws IOException (as the loader does) on any format error. */
    public Object load(File f) throws java.io.IOException {
        try { return load.invoke(null, f); }
        catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof java.io.IOException) throw (java.io.IOException) e.getCause();
            throw wrap(e);
        } catch (Exception e) { throw wrap(e); }
    }

    @SuppressWarnings("unchecked")
    public List<String> validate(Object mesh) {
        try { return (List<String>) validate.invoke(mesh); } catch (Exception e) { throw wrap(e); }
    }

    public int triCount(Object mesh) { try { return triCount.getInt(mesh); } catch (Exception e) { throw wrap(e); } }
    public int vertCount(Object mesh) { try { return vertCount.getInt(mesh); } catch (Exception e) { throw wrap(e); } }
    public float[] bounds(Object mesh) { try { return (float[]) bounds.get(mesh); } catch (Exception e) { throw wrap(e); } }
    public int[] compSize(Object mesh) { try { return (int[]) compSize.get(mesh); } catch (Exception e) { throw wrap(e); } }

    /** locate(): triangle number or -1. */
    public int locate(Object mesh, float x, float y, float z, int mode) {
        try {
            Object h = locate.invoke(mesh, x, y, z, mode);
            return h == null ? -1 : hitTri.getInt(h);
        } catch (Exception e) { throw wrap(e); }
    }

    /** Height of the highest triangle under (x, z) over the whole height range, NaN when the point is off the mesh. */
    public float surfaceAt(Object mesh, float x, float z) {
        try {
            Object h = rayDown.invoke(mesh, x, 1e6f, z, 2e6f);
            return h == null ? Float.NaN : hitY.getFloat(h);
        } catch (Exception e) { throw wrap(e); }
    }

    public float[][] randomPoints(Object mesh, float x, float y, float z, float radius, int count, Random rnd) {
        try { return (float[][]) randomPoints.invoke(mesh, x, y, z, radius, count, rnd); } catch (Exception e) { throw wrap(e); }
    }

    /** Result of a path query: ok = source and destination located and at least two waypoints; err from checkPath. */
    public static final class Path {
        public boolean ok;
        public int src, dst, points;
        public String err;
        public float[] xz;
    }

    public Path path(Object mesh, float[] from, float[] to, boolean jitter, Random rnd) {
        try { return result(mesh, path.invoke(mesh, from, to, jitter, rnd)); } catch (Exception e) { throw wrap(e); }
    }

    public Path randomPath(Object mesh, float[] from, boolean preferHigh, Random rnd) {
        try { return result(mesh, randomPath.invoke(mesh, from, preferHigh, rnd)); } catch (Exception e) { throw wrap(e); }
    }

    private Path result(Object mesh, Object pr) throws Exception {
        Path p = new Path();
        p.src = prSrc.getInt(pr); p.dst = prDst.getInt(pr);
        p.points = (Integer) points.invoke(pr);
        p.xz = (float[]) prXz.get(pr);
        p.ok = p.src >= 0 && p.dst >= 0 && p.points >= 2;
        if (p.ok) p.err = (String) checkPath.invoke(mesh, pr);
        return p;
    }
}
