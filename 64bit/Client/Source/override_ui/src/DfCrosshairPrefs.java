// override_ui (crosshair, 2026-10-23, Source/notes/crosshair.md): every crosshair setting of a character - one
// crosshair for all weapons, or one each for melee / bow / magic - and their text form (the per-character file).
// Pure Java (the headless checks use it).
//
// File dfcrosshair.xml in the character folder (DfCrosshair saves it through DfPrefsIO: .bak of the last good file,
// read back after writing, per server). One element per crosshair, its look as a share code (which carries its own
// check character), so a cut or damaged file is detected and the backup is used instead:
//   <DfCrosshair version="1" perWeapon="0" scaleRes="0" seeded="0">
//     <Crosshair for="all" code="DF1-....."/>  ... melee, bow, magic
//   </DfCrosshair>
public final class DfCrosshairPrefs {
    public static final int ALL = 0, MELEE = 1, BOW = 2, MAGIC = 3;
    public static final String[] KEYS = {"all", "melee", "bow", "magic"};
    public static final String[] MODE_NAMES = {"All weapons", "Melee", "Bow", "Magic"};

    public boolean perWeapon = false;
    /** grow everything with the screen height (1080 p = as set; 1440 p x 1.33, 2160 p x 2) */
    public boolean scaleRes = false;
    public final DfCrosshairProfile[] profiles = new DfCrosshairProfile[4];
    /** the per-weapon crosshairs were filled once (from the all-weapons one) */
    public boolean weaponsSeeded = false;

    public DfCrosshairPrefs() {
        for (int i = 0; i < 4; i++) profiles[i] = DfCrosshairProfile.defaults();
    }

    public DfCrosshairPrefs copy() {
        DfCrosshairPrefs p = new DfCrosshairPrefs();
        p.set(this);
        return p;
    }

    public void set(DfCrosshairPrefs o) {
        perWeapon = o.perWeapon;
        scaleRes = o.scaleRes;
        weaponsSeeded = o.weaponsSeeded;
        for (int i = 0; i < 4; i++) profiles[i] = o.profiles[i].copy();
    }

    /** the crosshair to draw for a weapon mode (bwm: 1 unarmed, 2 combat, 3 spell, 4 tool) */
    public DfCrosshairProfile forMode(int weaponMode, boolean melee) {
        if (!perWeapon) return profiles[ALL];
        return profiles[slotFor(weaponMode, melee)];
    }

    /** weapon mode -> MELEE / BOW / MAGIC (unarmed and tools count as melee) */
    public static int slotFor(int weaponMode, boolean melee) {
        if (weaponMode == 3) return MAGIC;
        if (weaponMode == 2 && !melee) return BOW;
        return MELEE;
    }

    /** turning "one per weapon" on the first time: every weapon starts with the all-weapons crosshair */
    public void setPerWeapon(boolean on) {
        if (on && !weaponsSeeded) {
            for (int i = 1; i < 4; i++) profiles[i] = profiles[ALL].copy();
            weaponsSeeded = true;
        }
        perWeapon = on;
    }

    public static double resolutionScale(int screenH, boolean on) {
        if (!on || screenH <= 1080) return 1.0;
        return Math.min(3.0, screenH / 1080.0);
    }

    // ---- file (XML, so DfPrefsIO keeps a .bak of the last good file and detects a torn one) ------------------------

    public String write() {
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        b.append("<!-- Darkfall Infinite crosshair settings: change them in game (Options > Crosshair Options, or /crosshair). -->\n");
        b.append("<DfCrosshair version=\"1\" perWeapon=\"").append(perWeapon ? 1 : 0).append("\" scaleRes=\"").append(scaleRes ? 1 : 0)
                .append("\" seeded=\"").append(weaponsSeeded ? 1 : 0).append("\">\n");
        for (int i = 0; i < 4; i++) {
            b.append("  <Crosshair for=\"").append(KEYS[i]).append("\" code=\"").append(profiles[i].encode()).append("\"/>\n");
        }
        b.append("</DfCrosshair>\n");
        return b.toString();
    }

    /** file text -> settings, or null when it is damaged (cut short, a bad code, a crosshair missing) */
    public static DfCrosshairPrefs read(String text) {
        if (text == null) return null;
        int open = text.indexOf("<DfCrosshair ");
        int close = text.indexOf("</DfCrosshair>");
        if (open < 0 || close < open) return null;
        int headEnd = text.indexOf('>', open);
        if (headEnd < 0 || headEnd > close) return null;
        String head = text.substring(open, headEnd);
        DfCrosshairPrefs p = new DfCrosshairPrefs();
        p.perWeapon = "1".equals(attr(head, "perWeapon"));
        p.scaleRes = "1".equals(attr(head, "scaleRes"));
        p.weaponsSeeded = "1".equals(attr(head, "seeded"));
        boolean[] got = new boolean[4];
        int at = headEnd;
        while (true) {
            int e = text.indexOf("<Crosshair ", at);
            if (e < 0 || e > close) break;
            int end = text.indexOf("/>", e);
            if (end < 0 || end > close) return null;
            String el = text.substring(e, end);
            String who = attr(el, "for");
            for (int s = 0; s < 4; s++) {
                if (KEYS[s].equals(who)) {
                    DfCrosshairProfile pr = DfCrosshairProfile.decode(attr(el, "code"));
                    if (pr == null) return null;
                    p.profiles[s] = pr;
                    got[s] = true;
                }
            }
            at = end;
        }
        for (int s = 0; s < 4; s++) if (!got[s]) return null;
        return p;
    }

    static String attr(String el, String name) {
        String k = " " + name + "=\"";
        int i = el.indexOf(k);
        if (i < 0) return null;
        int j = el.indexOf('"', i + k.length());
        return j < 0 ? null : el.substring(i + k.length(), j);
    }
}
