// override_ui [character creation 2026-10-31, owner: "zoomable with the mouse wheel"]: the lobby desktop (fna.giY) = the jar's dnw
// with the wheel taken while the character creator's appearance step shows: notches up zoom towards the face, down out to the
// whole body (DfCharCreate.zoomBy, clamped between the two framings). Everywhere else the wheel is routed as before.
public class DfCcDesktop extends dnw {
    public DfCcDesktop(kns k, String name, boolean b) {
        super(k, name, b);
    }

    @Override
    protected boolean ar(int d) {
        DfCharCreate cc = DfCharCreate.current;
        if (cc != null && cc.appearance && d != 0) {
            cc.zoomBy(d > 0 ? 1 : -1);
            return true;
        }
        return super.ar(d);
    }
}
