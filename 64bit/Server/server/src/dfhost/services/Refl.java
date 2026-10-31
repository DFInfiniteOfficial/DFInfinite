package dfhost.services;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * Reflection helpers. The game classes live in the default package with obfuscated, mostly package-private
 * members, so a named package cannot reference them at compile time: every request/response field is read and
 * written by name here (names as in Source/catalog/proxy_table.csv and the decompiled Java).
 */
final class Refl {
    private Refl() {}

    private static final Map<String, Class<?>> classes = new HashMap<String, Class<?>>();
    private static final Map<String, Field> fields = new HashMap<String, Field>();

    static synchronized Class<?> cls(String name) {
        Class<?> c = classes.get(name);
        if (c == null && !classes.containsKey(name)) {
            try { c = Class.forName(name); } catch (Throwable e) { c = null; }
            classes.put(name, c);
        }
        return c;
    }

    static boolean isA(Object o, String className) {
        Class<?> c = cls(className);
        return c != null && o != null && c.isInstance(o);
    }

    static Object newInstance(String className) {
        try {
            Constructor<?> ctor = cls(className).getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Throwable e) {
            throw new IllegalStateException("cannot instantiate " + className + ": " + e, e);
        }
    }

    /** Instance through a specific constructor (the game's payload classes have no no-arg constructor, e.g. mq). */
    static Object newInstance(String className, Class<?>[] types, Object[] args) {
        try {
            Constructor<?> ctor = cls(className).getDeclaredConstructor(types);
            ctor.setAccessible(true);
            return ctor.newInstance(args);
        } catch (Throwable e) {
            throw new IllegalStateException("cannot instantiate " + className + ": " + e, e);
        }
    }

    static synchronized Field field(Class<?> c, String name) {
        String key = c.getName() + "#" + name;
        Field f = fields.get(key);
        if (f != null || fields.containsKey(key)) return f;
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                f = k.getDeclaredField(name);
                f.setAccessible(true);
                break;
            } catch (NoSuchFieldException ignored) { }
        }
        fields.put(key, f);
        return f;
    }

    static boolean has(Object o, String name) { return o != null && field(o.getClass(), name) != null; }

    static Object get(Object o, String name) {
        Field f = field(o.getClass(), name);
        if (f == null) throw new IllegalArgumentException(o.getClass().getName() + " has no field " + name);
        try { return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    static Object getOr(Object o, String name, Object dflt) {
        if (o == null) return dflt;
        Field f = field(o.getClass(), name);
        if (f == null) return dflt;
        try { return f.get(o); } catch (IllegalAccessException e) { return dflt; }
    }

    static void set(Object o, String name, Object v) {
        Field f = field(o.getClass(), name);
        if (f == null) throw new IllegalArgumentException(o.getClass().getName() + " has no field " + name);
        try { f.set(o, v); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    static int getInt(Object o, String name) { Object v = getOr(o, name, null); return v instanceof Number ? ((Number) v).intValue() : 0; }
    static float getFloat(Object o, String name) { Object v = getOr(o, name, null); return v instanceof Number ? ((Number) v).floatValue() : 0f; }
    static boolean getBool(Object o, String name) { Object v = getOr(o, name, null); return v instanceof Boolean && (Boolean) v; }
    static String getStr(Object o, String name) { Object v = getOr(o, name, null); return v == null ? null : v.toString(); }

    /** Short "field=value" dump of the declared fields (whole hierarchy), for logs. */
    static String dump(Object o) {
        if (o == null) return "null";
        StringBuilder sb = new StringBuilder(o.getClass().getName()).append('{');
        boolean first = true;
        for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    String s;
                    if (v instanceof Object[]) s = "[" + ((Object[]) v).length + "]";
                    else if (v instanceof int[]) s = "int[" + ((int[]) v).length + "]";
                    else s = String.valueOf(v);
                    if (s.length() > 80) s = s.substring(0, 80) + "...";
                    if (!first) sb.append(", ");
                    sb.append(f.getName()).append('=').append(s);
                    first = false;
                } catch (Throwable ignored) { }
            }
        }
        return sb.append('}').toString();
    }

    static Object getStatic(String className, String name) {
        Class<?> c = cls(className);
        Field f = c == null ? null : field(c, name);
        if (f == null) return null;
        try { return f.get(null); } catch (IllegalAccessException e) { return null; }
    }
}
