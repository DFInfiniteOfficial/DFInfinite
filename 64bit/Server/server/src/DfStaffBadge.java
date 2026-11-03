/*
 * [staff badge toggle 2026-11-01] /badge on|off (the hidden chat line "!badge ..."): a GM or Admin character hides or shows the
 * shield badge over his head, for every viewer, kept per character across relogs.
 *
 * How the badge is made (CFR java_1048debug): the server copies the PSO's account level (jis.jBx) into the body attribute 1136
 * "Player Access Level" (jis.bQS at login, jis.d on a level change); every client's dll.b(biu) reads that attribute and attaches
 * the special effect se_pe_admin_01 (isAdmin = 16) or se_pe_gm_01 (isGM = TRAINEE = GAME_MASTER_02 or higher). Nothing on the
 * server reads 1136 back except the AI's tower targeting (kgj SFAITowerTarget: "staff" = 1136 > PLAYER, never shot).
 * So "hidden" = the body attribute says GAME_MASTER_01 (1): no client draws a badge (1 is neither isGM nor isAdmin), towers still
 * treat the character as staff, and the real level (jis.bRw, every command / ingress gate) is untouched. gm_invisibility is a
 * separate game feature and is not touched.
 *
 * The game rewrites 1136 at login / level change, so tick() (DfChatCommands.tick, GameLogic game thread) re-applies the hidden
 * value every 250 ms for the online hidden characters. Characters (M = object space id) are kept in staff_badge.properties
 * (hidden=M,M,...): -Ddfhost.badge.file, else next to -Ddfhost.ext.file (the stack's state folder), else ../staff_badge.properties.
 * The command's tier is Support (staff only, checked on the server with the sender's PSO level); Support 1 has no badge to hide.
 */
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;

final class DfStaffBadge {
    private DfStaffBadge() {
    }

    static final int ATTR = 1136;          // "Player Access Level" (nc)
    static final int HIDDEN_VALUE = 1;     // GAME_MASTER_01: below TRAINEE (no se_pe_gm_01), above PLAYER (towers)
    static final int BADGE_MIN = 2;        // SFPlayerAccessLevelType.TRAINEE = GAME_MASTER_02: the lowest level with a badge

    static final String[] DETAILS = {
            "/badge          shows whether your staff badge is shown or hidden",
            "/badge off      hides the shield badge over your head for everyone (kept after relog)",
            "/badge on       shows it again",
            "Only GM and Admin characters have a badge. /gm_invisibility is separate."};

    static final TreeSet<Integer> hidden = new TreeSet<Integer>();
    static boolean loaded = false;
    static long nextApply = 0;
    static int applied = 0;

    static File file() {
        String f = System.getProperty("dfhost.badge.file");
        if (f != null && f.trim().length() > 0) return new File(f.trim());
        String ext = System.getProperty("dfhost.ext.file");
        if (ext != null && ext.trim().length() > 0) {
            File p = new File(ext.trim()).getParentFile();
            if (p != null) return new File(p, "staff_badge.properties");
        }
        return new File("../staff_badge.properties");
    }

    static void load() {
        if (loaded) return;
        loaded = true;
        File f = file();
        if (!f.isFile()) {
            log("no " + f.getPath() + " yet: every staff badge shown");
            return;
        }
        try {
            Properties p = new Properties();
            FileInputStream in = new FileInputStream(f);
            try {
                p.load(in);
            } finally {
                in.close();
            }
            for (String s : p.getProperty("hidden", "").split("[,\\s]+")) {
                if (s.length() == 0) continue;
                try {
                    hidden.add(Integer.valueOf(Integer.parseInt(s)));
                } catch (NumberFormatException e) {
                }
            }
            log("loaded " + f.getPath() + ": " + hidden.size() + " hidden badge(s) " + hidden);
        } catch (Throwable e) {
            log("could not read " + f.getPath() + ": " + e);
        }
    }

    static boolean save() {
        File f = file();
        try {
            StringBuilder b = new StringBuilder();
            for (Integer m : hidden) b.append(b.length() > 0 ? "," : "").append(m);
            Properties p = new Properties();
            p.setProperty("hidden", b.toString());
            File dir = f.getAbsoluteFile().getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                p.store(out, "staff badge: characters (M) whose badge is hidden (DfStaffBadge, /badge on|off)");
            } finally {
                out.close();
            }
            if (f.exists() && !f.delete()) throw new java.io.IOException("cannot replace " + f);
            if (!tmp.renameTo(f)) throw new java.io.IOException("cannot rename " + tmp + " to " + f);
            return true;
        } catch (Throwable e) {
            log("could not write " + f.getPath() + ": " + e);
            return false;
        }
    }

    /** the real account level of the body's player (PSO), -1 when unknown */
    static int realLevel(beo body) {
        try {
            jis p = body.Kw();
            return p == null || p.bRw() == null ? -1 : p.bRw().ordinal();
        } catch (Throwable e) {
            return -1;
        }
    }

    /** puts the attribute the clients draw from in line with the hidden state; true when it changed */
    static boolean apply(beo body, boolean hide) {
        int lv = realLevel(body);
        if (lv < 0) return false;
        int want = hide && lv >= BADGE_MIN ? HIDDEN_VALUE : lv;
        dxl a = body.aup();
        if (a == null || a.ju(ATTR) == null) return false;
        if (a.jv(ATTR) == want) return false;
        a.az(ATTR, want);
        return true;
    }

    /** GameLogic game thread, every tick (DfChatCommands.tick) */
    static void tick() {
        load();
        if (hidden.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now < nextApply) return;
        nextApply = now + 250;
        List<beo> bodies = DfSkillExt.onlineBodies();
        for (beo b : bodies) {
            if (!hidden.contains(Integer.valueOf(b.getGUID().getObjectSpaceGUID()))) continue;
            try {
                if (apply(b, true)) {
                    applied++;
                    if (applied <= 50) log("badge hidden again for " + DfSkillExt.who(b) + " (M=" + b.getGUID().getObjectSpaceGUID() + ", the game had reset it)");
                }
            } catch (Throwable e) {
                log("apply failed for " + DfSkillExt.who(b) + ": " + e);
            }
        }
    }

    static void command(DfChatCommands.Ctx c) {
        load();
        beo body = DfChatCommands.body(c.pso);
        if (body == null) {
            c.error("No character body on this server node - enter the world first.");
            return;
        }
        Integer m = Integer.valueOf(body.getGUID().getObjectSpaceGUID());
        String a = c.args.length == 0 ? "" : c.args[0].toLowerCase();
        boolean has = c.level >= BADGE_MIN;
        if (a.length() == 0 || a.equals("status")) {
            if (!has) c.say("Your character has no staff badge (only GM and Admin characters show one).");
            else c.say("Your staff badge is " + (hidden.contains(m) ? "HIDDEN" : "SHOWN") + ". /badge on or /badge off changes it.");
            return;
        }
        boolean off;
        if (a.equals("off") || a.equals("hide") || a.equals("false") || a.equals("0")) off = true;
        else if (a.equals("on") || a.equals("show") || a.equals("true") || a.equals("1")) off = false;
        else {
            c.error("Usage: /badge [on|off]");
            return;
        }
        if (!has) {
            c.say("Your character has no staff badge (only GM and Admin characters show one); nothing to change.");
            return;
        }
        boolean was = hidden.contains(m);
        if (off) hidden.add(m);
        else hidden.remove(m);
        boolean saved = was == off || save();
        apply(body, off);
        DfChatCommands.audit("/badge " + (off ? "off" : "on") + " by " + c.pso.kQ() + " (level " + c.level + ", M=" + m + ")" + (saved ? "" : " NOT SAVED"));
        c.say("Your staff badge is now " + (off ? "HIDDEN from everyone" : "SHOWN") + (was == off ? " (it already was)" : "") + "."
                + (saved ? "" : " Warning: it could not be saved, it is back after your next login."));
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[badge] " + s);
        } catch (Throwable e) {
            dkh.c(3, "DfStaffBadge", s);
        }
    }
}
