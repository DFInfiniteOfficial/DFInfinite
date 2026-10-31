package dfhost.services;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

/**
 * Resource module (SFResourceModule) emulation. Requests extend egv (SFResourceRequestBase); the request type is
 * egv.flA (factory gqy.xa), the response type SFResourceResponseBase.fuk (receivers switch on aFn()).
 *
 *  flA  request                         -> response (fuk)                      native handler
 *   1   adf SFResourceAssembleRequest    -> exm SFResourceAssembleObjectResponse (1)   FUN_01235140 (0xad)
 *  10   gws SFResourceAssembleSpawnRequest -> eyu SFResourceAssembleSpawnResponse (4)  FUN_01234a10 (0xae)
 *  16   kkc SFResourceLevelAssembleRequest -> csa SFResourceLevelAssembleResponse (8)  FUN_012350e0 (0x178)
 *   8   aci SFResourceRequest (audio)    -> ll  audio assemble response (6), always SF_NOT_SUPPORTED here
 * Everything else in the family is renderer/worldbuilder-side (meshes, textures, shaders, terrain editing) and is
 * logged as unknown without a response (no response class with a result field is known for them).
 */
final class ResourceService {
    private final NativeServices s;
    private int engineCounter = 0;
    private final Set<String> unresolvedLogged = new HashSet<String>();
    int unresolved = 0, resolved = 0;
    /** Fail assemble requests whose file cannot be found (native: SF_NOT_FOUND). Default: answer OK and count. */
    boolean strict = Boolean.getBoolean("dfhost.services.strictAssemble");

    ResourceService(NativeServices s) { this.s = s; }

    boolean handle(Object req, NativeServices.Stat st) {
        int type = Refl.getInt(req, "flA");
        switch (type) {
            case 1: assemble(req, st); return true;
            case 10: assembleSpawn(req, st); return true;
            case 16: level(req, st); return true;
            case 8: audio(req, st); return true;
            default:
                st.unknown++;
                s.unknown(req, "resource request type " + type + " has no server-side emulation");
                return true;
        }
    }

    // ---------------------------------------------------------------- adf -> exm
    /**
     * Native FUN_01235140: response.ada = request.ada, response.bT = request.bT (the engine GUID the Java chose,
     * usually its own GUID or its ckF), cW = 0 and ResourceType = request.ObjectType (when > 0) on success;
     * cW = -5 (SF_NOT_FOUND) and ResourceType = -1 when the resource is not in the repository; cW = -1 when the
     * xml could not be assembled. With action 0x80 (AssignGUID) the module assigns a fresh engine GUID.
     */
    private void assemble(Object req, NativeServices.Stat st) {
        String file = Refl.getStr(req, "aeI");
        int objectType = Refl.getInt(req, "ObjectType");
        int action = Refl.getInt(req, "ajs");
        SFGUID engine = (SFGUID) Refl.getOr(req, "bT", null);
        if (engine == null || (action & 0x80) != 0) engine = newEngineGuid(req);

        Object r = Refl.newInstance("exm");
        Refl.set(r, "ada", Refl.getOr(req, "ada", null));
        Refl.set(r, "bT", engine);
        int result = resolve(file);
        if (result == NativeServices.SF_OK) {
            Refl.set(r, "cW", NativeServices.SF_OK);
            Refl.set(r, "rX", "");
            Refl.set(r, "ResourceType", objectType > 0 ? objectType : resourceType(file));
            // the assembled object enters the sensor index (engine GUID, owner, type, position)
            s.sensors.objectCreated(engine, (SFGUID) Refl.getOr(req, "ada", null), (SFGUID) Refl.getOr(req, "eQ", null),
                    Refl.getInt(r, "ResourceType"), (SFVector3) Refl.getOr(req, "Position", null));
            if (RequestService.DISC_RAY_FAN) s.sensors.objectModel(engine, file);   // [W2-C/W2-D] DiscService only
        } else {
            Refl.set(r, "cW", result);
            Refl.set(r, "rX", "Could not assemble this object: " + file);
            Refl.set(r, "ResourceType", -1);
            st.failed++;
        }
        st.answered++;
        s.sendResource(r);
    }

    // ---------------------------------------------------------------- gws -> eyu
    /** Same as assemble, plus the spawn position/rotation the receiver (bdf) copies into the object. */
    private void assembleSpawn(Object req, NativeServices.Stat st) {
        String file = Refl.getStr(req, "aeI");
        int objectType = Refl.getInt(req, "ObjectType");
        SFGUID engine = (SFGUID) Refl.getOr(req, "bT", null);
        if (engine == null) engine = newEngineGuid(req);
        Object r = Refl.newInstance("eyu");
        Refl.set(r, "ada", Refl.getOr(req, "ada", null));
        Refl.set(r, "bT", engine);
        // the spawn transform rides in the attached move request (gws.cvc, a gng); keep the object where it is
        // when there is none (bdf.receiveResourceResponse copies Position/Rotation unconditionally)
        Object move = Refl.getOr(req, "cvc", null);
        Object pos = move == null ? null : Refl.getOr(move, "Position", null);
        Object rot = move == null ? null : Refl.getOr(move, "Rotation", null);
        if (pos == null) pos = new SFVector3();
        if (rot == null) rot = Refl.newInstance("jei");
        Refl.set(r, "Position", pos);
        Refl.set(r, "Rotation", rot);
        int result = resolve(file);
        Refl.set(r, "cW", result);
        Refl.set(r, "rX", result == 0 ? "" : "Could not assemble this object: " + file);
        Refl.set(r, "ResourceType", result == 0 ? (objectType > 0 ? objectType : resourceType(file)) : -1);
        if (result != 0) st.failed++;
        else { s.sensors.objectCreated(engine, (SFGUID) Refl.getOr(req, "ada", null), (SFGUID) Refl.getOr(req, "eQ", null),
                Refl.getInt(r, "ResourceType"), (SFVector3) pos);
            if (RequestService.DISC_RAY_FAN) {
                s.sensors.objectModel(engine, file);   // [W2-C/W2-D] DiscService only
                // [faithful melee 2026-10-29] the spawn rotation too: the ray fan tests a wall / gate in its own frame
                if (rot != null && Refl.cls("jei") != null && rot.getClass() == Refl.cls("jei")) {
                    float qx = Refl.getFloat(rot, "x"), qy = Refl.getFloat(rot, "y"), qz = Refl.getFloat(rot, "z"), qw = Refl.getFloat(rot, "jxk");
                    float n = qx * qx + qy * qy + qz * qz + qw * qw;
                    if (n > 0.5f && n < 1.5f) s.sensors.objectRotated(engine, qx, qy, qz, qw);
                }
            }
        }
        st.answered++;
        s.sendResource(r);
    }

    // ---------------------------------------------------------------- kkc -> csa
    /** Native FUN_012350e0: csa.ada = request.ada, csa.dYt = level file, cW = (level found) ? 0 : -1. */
    private void level(Object req, NativeServices.Stat st) {
        String file = Refl.getStr(req, "dYt");
        File f = s.data.level(file);
        Object r = Refl.newInstance("csa");
        Refl.set(r, "ada", Refl.getOr(req, "ada", null));
        Refl.set(r, "dYt", file);
        Refl.set(r, "cW", f != null ? NativeServices.SF_OK : NativeServices.SF_ERROR);
        if (f == null) st.failed++;
        st.answered++;
        s.sendResource(r);
    }

    // ---------------------------------------------------------------- aci -> ll (failure)
    /**
     * aci (type 8, "SFResourceRequest: XMLFilename, ObjectGUID") is only sent for audio resources (ixv, mz, ljp:
     * "Created AudioResource ..."); its answer is ll (fuk 6), which lob / bmy / SFSpecialEffectAudioAtom read as
     * the audio assemble response ("handleResourceAudioAssembleResponse() : error assembling audio resource").
     * A server host has no audio module: answer SF_NOT_SUPPORTED instead of leaving the requester waiting.
     */
    private void audio(Object req, NativeServices.Stat st) {
        Object r = Refl.newInstance("ll");
        Refl.set(r, "ada", Refl.getOr(req, "ada", null));
        Refl.set(r, "bT", Refl.getOr(req, "bT", null));
        Refl.set(r, "cW", NativeServices.SF_NOT_SUPPORTED);
        Refl.set(r, "rX", "audio resources are not emulated on the server host: " + Refl.getStr(req, "aeI"));
        st.failed++;
        st.answered++;
        s.sendResource(r);
    }

    // ---------------------------------------------------------------- helpers
    private int resolve(String file) {
        if (file == null || file.length() == 0) return NativeServices.SF_NOT_FOUND;
        if (s.data.resource(file) != null || s.data.treeEntry(file) != null) { resolved++; return NativeServices.SF_OK; }
        unresolved++;
        if (unresolvedLogged.size() < 20 && unresolvedLogged.add(file.toLowerCase())) {
            NativeServices.log("services: assemble: resource '" + file + "' not found under " + s.data.root
                    + (strict ? " -> SF_NOT_FOUND" : " (answering OK; -Ddfhost.services.strictAssemble=true fails it)"));
        }
        return strict ? NativeServices.SF_NOT_FOUND : NativeServices.SF_OK;
    }

    private final java.util.Map<String, Integer> typeByFile = new java.util.HashMap<String, Integer>();

    /**
     * Resource-tree type for an assembled description file. [2026-10-21] Monsters and NPCs are assembled from
     * animations/<name>.xml with ObjectType 0; that file names its resource (<ResourceType Value="r_..."/>), which
     * the native assembler resolved through the resource tree. Without this every monster sat in the sensor index
     * with type 0 and the AOI consumers (idi/eka/lfu, lft.Kn) and the melee target filter dropped them.
     */
    private int resourceType(String file) {
        if (file == null) return 0;
        DataFiles.TreeEntry e = s.data.treeEntry(file);
        if (e != null) return e.type;
        synchronized (typeByFile) {
            Integer cached = typeByFile.get(file);
            if (cached != null) return cached;
        }
        int type = 0;
        try {
            java.io.File f = s.data.resource(file);   // same search prefixes as the assemble resolver (xml/ first)
            if (f != null && f.isFile()) {
                byte[] buf = new byte[(int) Math.min(f.length(), 256 * 1024)];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try { int off = 0, r; while (off < buf.length && (r = in.read(buf, off, buf.length - off)) > 0) off += r; } finally { in.close(); }
                String text = new String(buf, "UTF-8");
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<ResourceType\\s+Value=\"([^\"]+)\"").matcher(text);
                if (m.find()) {
                    DataFiles.TreeEntry t = s.data.treeEntry(m.group(1));
                    if (t != null) type = t.type;
                    else NativeServices.log("resource: " + file + " names resource '" + m.group(1) + "' which is not in the tree");
                }
            }
        } catch (Throwable ex) {
            NativeServices.log("resource: type lookup failed for " + file + ": " + ex);
        }
        synchronized (typeByFile) { typeByFile.put(file, type); }
        return type;
    }

    private SFGUID newEngineGuid(Object req) {
        SFGUID ada = (SFGUID) Refl.getOr(req, "ada", null);
        int node = ada != null ? ada.getNodeID() : 0;
        // engine-side objects: a private object space id that no Java object space uses
        return new SFGUID(node, 0xFFFFFF0, (++engineCounter) & SFGUID.BITFILTER_OBJECT_ID);
    }
}
