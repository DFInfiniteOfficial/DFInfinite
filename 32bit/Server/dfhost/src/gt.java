/*
 * [spell effects 2026-10-23, Source/notes/spell_effects.md 7] SERVER-SIDE override of gt (the position grid kjm uses to
 * send positional special effects - ground explosions, ground-target spells, misses - to the players near them).
 * Source: Source/java_1048debug/gt.java (CFR 0.152), one change in a(SFVector3, List): the query visited the cells
 * trunc(x/R - 0.5) .. trunc(x/R + 0.5) but filters by distance <= R (R = ilx.iVK = 300 m), so it was complete only within
 * R/2 = 150 m per axis; a player 150-300 m away got the effect or not depending on where the cell borders fell. It now
 * visits trunc((x - R)/R) .. trunc((x + R)/R) (cell index = trunc(v/R) is monotonic, so every point within R is found):
 * everyone within 300 m gets the effect (players see each other to ~135-175 m, the AOI radius).
 * Installed in Source/server_host/classes only (default package, before the jar on the class path).
 */
import java.util.HashMap;
import java.util.List;
import spenefett.util.SFVector3;

public class gt {
    private final float Radius;
    private HashMap lt = new HashMap();
    private HashMap lu = new HashMap();

    public gt(float f2) {
        this.Radius = f2;
    }

    public void clear() {
        this.lt.clear();
        this.lu.clear();
    }

    public void a(Object object, SFVector3 sFVector3) {
        int n2 = this.e(sFVector3);
        HashMap<Object, SFVector3> hashMap = (HashMap<Object, SFVector3>)this.lt.get(n2);
        if (hashMap == null) {
            hashMap = new HashMap<Object, SFVector3>();
            this.lt.put(n2, hashMap);
        }
        assert (!hashMap.containsKey(object));
        hashMap.put(object, sFVector3);
        assert (!this.lu.containsKey(object));
        this.lu.put(object, n2);
    }

    public boolean remove(Object object) {
        if (this.lu.containsKey(object)) {
            int n2 = (Integer)this.lu.get(object);
            this.lu.remove(object);
            assert (this.lt.containsKey(n2));
            ((HashMap)this.lt.get(n2)).remove(object);
            return true;
        }
        return false;
    }

    public void b(Object object, SFVector3 sFVector3) {
        this.remove(object);
        this.a(object, sFVector3);
    }

    public void a(SFVector3 sFVector3, List list) {
        int n2 = (int)((sFVector3.x - this.Radius) / this.Radius);
        int n3 = (int)((sFVector3.x + this.Radius) / this.Radius);
        int n4 = (int)((sFVector3.y - this.Radius) / this.Radius);
        int n5 = (int)((sFVector3.y + this.Radius) / this.Radius);
        int n6 = (int)((sFVector3.z - this.Radius) / this.Radius);
        int n7 = (int)((sFVector3.z + this.Radius) / this.Radius);
        for (int i2 = n2; i2 <= n3; ++i2) {
            for (int i3 = n4; i3 <= n5; ++i3) {
                for (int i4 = n6; i4 <= n7; ++i4) {
                    this.a(i2, i3, i4, sFVector3, list);
                }
            }
        }
    }

    private int e(SFVector3 sFVector3) {
        int n2 = (int)(sFVector3.x / this.Radius);
        int n3 = (int)(sFVector3.y / this.Radius);
        int n4 = (int)(sFVector3.z / this.Radius);
        return this.a(n2, n3, n4);
    }

    private int a(int n2, int n3, int n4) {
        int n5 = -1918454973;
        int n6 = -669632447;
        int n7 = -887442657;
        int n8 = -1918454973 * n2 + -669632447 * n3 + -887442657 * n4;
        return n8;
    }

    private void a(int n2, int n3, int n4, SFVector3 sFVector3, List list) {
        int n5 = this.a(n2, n3, n4);
        HashMap hashMap = (HashMap)this.lt.get(n5);
        if (hashMap == null) {
            return;
        }
        for (Object k2 : hashMap.keySet()) {
            SFVector3 sFVector32 = (SFVector3)hashMap.get(k2);
            if (!(sFVector32.distanceLength(sFVector3) <= this.Radius)) continue;
            list.add(k2);
        }
    }
}

