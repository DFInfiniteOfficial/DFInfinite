package dfhost.frontend;

import java.lang.reflect.Array;

import dfhost.cluster.NodeLink;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyCodecException;
import dfhost.proxy.ProxyTable;
import dfhost.proxy.ProxyTable.ProxyClass;
import dfhost.proxy.ProxyTable.WireField;

/**
 * Builds and reads the few middleware messages the Frontend itself produces or inspects, through
 * {@link ProxyCodec} and the real game classes (test1048.jar), by wire-field name. Proxy ids from
 * Source/catalog/proxy_table.csv.
 */
public final class Msgs {
    /** 257 koe (node list). */
    public static final int P_KOE = 68;
    /** 258 cmq (client connect/disconnect, FE -> gld). */
    public static final int P_CMQ = 66;
    /** 262 evo (character create, client -> (C,1,1) -> gld). */
    public static final int P_EVO = 483;
    /** 263 akj (character created, gld -> client (C,21,3)). */
    public static final int P_AKJ = 484;
    /** 264 bna (character select, client -> (C,1,1), consumed). */
    public static final int P_BNA = 485;
    /** 265 fjo (login failure / kick, -> (C,1800,1)). */
    public static final int P_FJO = 234;
    /** 266 bsu (connection statistics subscribe, client -> (C,1800,2)). */
    public static final int P_BSU = 54;
    /** 269 gxb (server-node assignment query/answer, FE <-> gld). */
    public static final int P_GXB = 329;
    /** 281 htd (multicast group management, GL -> (G,1800,6)). */
    public static final int P_HTD = 440;
    /** 267 fjm (connection-sensor response {pt, ab, fm}, native -> the 266 sender). */
    public static final int P_FJM = 327;
    /** 268 dgc (connection-sensor event {BPSIn eqm, BPSOut eqn, FPS eqq, latency eqo, min eqr, ab, stabilized eqp}). */
    public static final int P_DGC = 171;
    /** 270 dky (undeliverable-message bounce {eud class, eub from, euc to, eue type}). */
    public static final int P_DKY = 349;
    /** 273 dsw (admin command to native nodes, e.g. to (65533,1800,1)). */
    public static final int P_DSW = 350;

    /** Short class name of a proxy id ("brv"), or "proxy N". */
    public String className(int proxyId) {
        if (proxyId == dfhost.cluster.PosData.TYPE) return "PosData/1";
        ProxyClass pc = table.byId(proxyId);
        return pc == null ? "proxy " + proxyId : pc.className;
    }

    private final ProxyCodec codec;
    private final ProxyTable table;

    public Msgs(ProxyCodec codec) {
        this.codec = codec;
        this.table = codec.table();
    }

    public ProxyCodec codec() {
        return codec;
    }

    /** Short class name for a proxy id ("gxb"), or "proxy N". */
    public String name(int proxyId) {
        ProxyClass pc = table.byId(proxyId);
        return pc == null ? "proxy " + proxyId : pc.className + (pc.javaMessageId > 0 ? "/" + pc.javaMessageId : "");
    }

    /** New message instance with header src/dst set. */
    public Object create(int proxyId, long src, long dst) throws ProxyCodecException {
        ProxyClass pc = table.byId(proxyId);
        if (pc == null) {
            throw new ProxyCodecException("proxy " + proxyId + " not in the table");
        }
        Object o = pc.newInstance();
        WireField[] h = pc.header();
        if (h.length > 0) {
            setField(h[0], o, table.newGuid(src));
        }
        if (h.length > 1) {
            setField(h[1], o, table.newGuid(dst));
        }
        return o;
    }

    /** Sets a payload field by its wire name; long values for SFGUID fields are converted. */
    public void set(Object msg, String field, Object value) throws ProxyCodecException {
        WireField f = field(msg, field);
        if (value instanceof Long && f.field() != null && f.field().getType() != long.class) {
            value = table.newGuid((Long) value);
        }
        setField(f, msg, value);
    }

    public Object get(Object msg, String field) throws ProxyCodecException {
        WireField f = field(msg, field);
        try {
            return f.field().get(msg);
        } catch (Exception e) {
            throw new ProxyCodecException("cannot read " + f, e);
        }
    }

    public int getInt(Object msg, String field) throws ProxyCodecException {
        Object v = get(msg, field);
        return v == null ? 0 : ((Number) v).intValue();
    }

    /** u64 of an SFGUID field (0 for null). */
    public long getGuid(Object msg, String field) throws ProxyCodecException {
        return table.guidValue(get(msg, field));
    }

    public long headerGuid(Object msg, int index) throws ProxyCodecException {
        ProxyClass pc = codec.classOf(msg);
        if (index >= pc.header().length) {
            return 0;
        }
        try {
            return table.guidValue(pc.header()[index].field().get(msg));
        } catch (IllegalAccessException e) {
            throw new ProxyCodecException("header " + index, e);
        }
    }

    public void setHeaderGuid(Object msg, int index, long value) throws ProxyCodecException {
        ProxyClass pc = codec.classOf(msg);
        setField(pc.header()[index], msg, table.newGuid(value));
    }

    public NodeLink.Frame toFrame(Object msg) throws ProxyCodecException {
        ProxyCodec.Encoded e = codec.encode(msg);
        return new NodeLink.Frame(e.proxyId, 0, e.src(), e.dst(), e.payload);
    }

    public Object decode(int proxyId, byte[] payload, long src, long dst) throws ProxyCodecException {
        return codec.decode(proxyId, payload, 0, payload.length, src, dst);
    }

    /** "gxb{gP=1, M=0, NodeID=1024, lf=300}" with GUIDs as (node,os,obj). */
    public String describe(Object msg) {
        try {
            ProxyClass pc = codec.classOf(msg);
            StringBuilder sb = new StringBuilder(pc.className).append('{');
            WireField[] p = pc.payload();
            for (int i = 0; i < p.length; i++) {
                sb.append(i == 0 ? "" : ", ").append(p[i].name).append('=').append(show(p[i].field().get(msg)));
            }
            return sb.append('}').toString();
        } catch (Exception e) {
            return String.valueOf(msg) + " (" + e + ")";
        }
    }

    private String show(Object v) throws ProxyCodecException {
        if (v == null) {
            return "null";
        }
        Class<?> gc = table.guidClass() == null ? null : table.guidClass().javaClass();
        if (gc != null && gc.isInstance(v)) {
            return Guid.str(table.guidValue(v));
        }
        if (v.getClass().isArray()) {
            int n = Array.getLength(v);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < Math.min(n, 16); i++) {
                sb.append(i == 0 ? "" : " ").append(show(Array.get(v, i)));
            }
            return sb.append(n > 16 ? " .. (" + n + ")]" : "]").toString();
        }
        if (v instanceof String) {
            String s = (String) v;
            return "'" + (s.length() > 80 ? s.substring(0, 80) + "..(" + s.length() + ")" : s) + "'";
        }
        return String.valueOf(v);
    }

    private WireField field(Object msg, String name) throws ProxyCodecException {
        ProxyClass pc = codec.classOf(msg);
        for (WireField f : pc.payload()) {
            if (f.name.equals(name)) {
                return f;
            }
        }
        for (WireField f : pc.header()) {
            if (f.name.equals(name)) {
                return f;
            }
        }
        throw new ProxyCodecException(pc + " has no wire field " + name);
    }

    private static void setField(WireField f, Object o, Object v) throws ProxyCodecException {
        try {
            f.field().set(o, v);
        } catch (Exception e) {
            throw new ProxyCodecException("cannot set " + f + " = " + v, e);
        }
    }
}
