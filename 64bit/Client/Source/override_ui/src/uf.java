// override_ui (2026-10-21): copied from Source/java_1048debug/uf.java; the document-size listener of bux now goes
// through bux.dfDocChanged() (the view keeps at least the scroll viewport's size). Source/notes/ui_overhaul.md 6.
/*
 * Decompiled with CFR 0.152.
 */
class uf
implements hcz {
    final /* synthetic */ bux RN;

    uf(bux bux2) {
        this.RN = bux2;
    }

    @Override
    public final void w() {
        this.RN.dfDocChanged();
    }
}

