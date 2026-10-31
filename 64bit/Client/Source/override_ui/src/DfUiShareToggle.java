// override_ui (map sharing, 2026-10-23; Source/notes/ui_overhaul.md 6h): the world map's "Share my position" switch in its
// bottom-left corner - a small card with the share glyph (green signal / grey with a red slash), the words and an on / off
// pill. A click sends "!mapshare off|on" (DfUiMapDots.toggle; the server keeps the choice per character and answers with
// share=0/1); hover explains it (reciprocal: off = they do not see you AND you do not see them). Default ON (the server's).
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import spenefett.util.SFPoint;
import spenefett.util.SFSize;

public final class DfUiShareToggle
extends alc {
    static final int W = 172, H = 30;
    static final lzk GLYPH_ON = new lzk(16, 16, "gui/dfui/hud/map_share_on.dds");
    static final lzk GLYPH_OFF = new lzk(16, 16, "gui/dfui/hud/map_share_off.dds");
    /** the switch at the right: a rounded 28 x 14 pill with its knob (worldmap_icons.switch) */
    static final lzk SWITCH_ON = new lzk(28, 14, "gui/dfui/hud/map_switch_on.dds");
    static final lzk SWITCH_OFF = new lzk(28, 14, "gui/dfui/hud/map_switch_off.dds");
    static final int SW_W = 28, SW_H = 14;
    private final bcs ud;
    private final DfAdminSkin sk;
    private final List comps = new ArrayList();
    private int shown = -2;

    DfUiShareToggle(bcs ud) {
        super(ud, null, SFPoint.ZERO, new SFSize(W, H));
        this.ud = ud;
        this.sk = new DfAdminSkin(ud);
        this.build();
    }

    /** the words on the card (also measured by ui_sim / the check render) */
    static String label(boolean on) {
        return on ? "Sharing position" : "Not sharing";
    }

    void build() {
        for (int i = 0; i < this.comps.size(); i++) ((eqi)this.comps.get(i)).remove();
        this.comps.clear();
        boolean on = DfUiMapDots.sharing();
        this.shown = DfUiMapDots.share;
        this.add(new DfUiMapLegend.Bg(this.ud, new SFSize(W, H), this.sk.flatCard));
        this.add(new DfUiMapLegend.Edge(this.ud, new SFSize(W, H), this.sk.cardBorder));
        this.add(new DfUiOverlay(this.ud, new SFPoint(9, (H - 16) / 2), new SFSize(16, 16), on ? GLYPH_ON : GLYPH_OFF));
        this.add(new DfUiBarSettings.Txt(this.ud, new SFPoint(31, 0), new SFSize(W - 31 - SW_W - 14, H),
                DfAdminSkin.text(12, 700, on ? DfUiTheme.TEXT : DfUiTheme.TEXT_DIM, false), label(on)));
        int sx = W - SW_W - 9, sy = (H - SW_H) / 2;
        this.add(new DfUiOverlay(this.ud, new SFPoint(sx, sy), new SFSize(SW_W, SW_H), on ? SWITCH_ON : SWITCH_OFF));
    }

    /** every frame (DfUiWorldMapView.frame): rebuild when the server's answer changed the state */
    void tick() {
        if (DfUiMapDots.share != this.shown) this.build();
    }

    private void add(eqi c) {
        this.c(c);
        this.comps.add(c);
    }

    @Override
    protected void G() {
        try {
            DfUiMapDots.toggle();
            this.build();
        } catch (Throwable t) {
            dkh.c(4, "DfUiShareToggle", "press: " + t);
        }
    }

    @Override
    protected void cK() {
        try {
            String[] t = DfUiMapDots.toggleHint();
            LinkedList l = new LinkedList();
            l.add(new az(this.ud.kEC, t[0]));
            for (int i = 1; i < t.length; i++) l.add(new az(this.ud.dED, t[i]));
            this.fvt.a(null, l);
        } catch (Throwable e) {
            dkh.c(4, "DfUiShareToggle", "hover: " + e);
        }
    }
}
