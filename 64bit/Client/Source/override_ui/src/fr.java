/*
 * fr = SFMeshObject base of the animated (igg) and assembled (biw) mesh objects. Decompiled with CFR 0.152 from
 * 64bit\Client\Build\All\test1048.jar (Research\Decompiles\java_1048debug\fr.java), unchanged except the doTick override and the two
 * package fields at the end: DF64 Unity scene mirror (DF64_UNITY_MIRROR=1 only) life-state report, see DfMirrorLife.
 * Built by rebuild64\tools\build_mirror_life.ps1 (OverrideFinish-checked against the jar's fr).
 */
import spenefett.gamelogic.framework.object.meshobject.SFMeshObjectConstants$MeshTypes;
import spenefett.util.SFGameTime;

public abstract class fr
extends bdf {
    protected boolean jE = false;
    protected String jF = null;

    public fr(SFMeshObjectConstants$MeshTypes sFMeshObjectConstants$MeshTypes) {
        super(sFMeshObjectConstants$MeshTypes);
        this.ObjectType = 13;
    }

    public final String dX() {
        return this.jF;
    }

    public final void B(String string) {
        this.jF = string;
    }

    @Override
    public final boolean dY() {
        return this.jE;
    }

    @Override
    protected void a(bdf bdf2) {
        super.a(bdf2);
        fr fr2 = (fr)bdf2;
        fr2.B(this.jF);
    }

    // ---- DF64 Unity mirror (not original) ----
    int dfMirrorLife = 0;
    long dfMirrorId = 0L;

    @Override
    public void doTick(SFGameTime sFGameTime) {
        super.doTick(sFGameTime);
        if (DfMirrorLife.ON) {
            DfMirrorLife.tick(this);
        }
    }
}
