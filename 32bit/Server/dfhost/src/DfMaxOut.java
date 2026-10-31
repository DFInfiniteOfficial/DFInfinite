/*
 * [tester token 2026-10-24, notes/tester_token.md] Shared "max out a character" helper (default package: game classes).
 *
 * A PORT of the arena max-out (Source/server_host/arena/src/DfArena.java maxOutStart / maxOutFinish / heal, commit 5e12432, agent A),
 * written as a standalone helper so the arena and the Tester's Token use the same code. The arena still has its own copy; it can
 * switch to this class later (DfArena.maxOutStart(e, now) -> DfMaxOut.start(e.body), maxOutFinish(e) -> DfMaxOut.finish(e.body)).
 *
 * The game's own GM paths, so persistence and replication are the game's:
 *   pass 1 (start):  every creatable skill / spell of the skill tree the character does not have yet is added at level 100 with the
 *                    message of the GM command skill_add_all (9235 afn, ayo = its tree expander); every attribute (Strength ..
 *                    Willpower) is set to its own maximum (what /attributes max does: efr.cL(cbw.abn()));
 *   pass 2 (finish): about 3 s later (the added skills exist by then) skill_set_level_for_all (4624 hhh ConfigType 9) puts every
 *                    skill at its own cap, then Health / Stamina / Mana are filled.
 * Only what is not at its max yet is changed; running it on a maxed character changes nothing.
 */
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class DfMaxOut {
    private DfMaxOut() {
    }

    /** Health, Mana, Stamina (nc attribute table) */
    static final int[] VITALS = {352, 384, 400};

    private static List<amg> allSkills;

    /** [2026-10-24 client crash fix] the CLIENT's skill definitions: dfdata/xml-files/client/skill/<lower-case name>.xml (relative to the
     *  GameLogic's working directory data/dev; -Ddfhost.maxout.clientSkillDir). A skill the client has no file for makes the real
     *  client shut down ("Could not open native file xml-files/client/skill/..." then "Shutdown Requested"), so only skills with a
     *  client file are ever granted, and never test / internal ones (name contains "test"). */
    static final String CLIENT_SKILL_DIR = System.getProperty("dfhost.maxout.clientSkillDir",
            new java.io.File("dfdata/xml-files/client/skill").isDirectory() ? "dfdata/xml-files/client/skill" : "xml-files/client/skill");   // GL cwd = data/dev
    static int skippedNoClient = 0, treeCreatable = 0;

    static boolean clientHas(String name) {
        if (name == null) return false;
        String n = name.toLowerCase();
        if (n.contains("test")) return false;
        return new java.io.File(CLIENT_SKILL_DIR, n + ".xml").isFile();
    }

    /** Every creatable skill / spell of the skill tree that the client also defines (computed once). */
    static synchronized List<amg> allSkills() {
        if (allSkills == null) {
            List l = new ArrayList();
            dux tree = hsj.bvK();
            new ayo().a(tree.getType(tree.awh().getName()), 100f, l);
            List<amg> r = new ArrayList<amg>();
            int skipped = 0;
            StringBuilder ex = new StringBuilder();
            for (Object o : l) {
                amg a = (amg) o;
                String name = tree.getName(a.SkillType);
                if (clientHas(name)) r.add(a);
                else {
                    skipped++;
                    if (ex.length() < 300) ex.append(ex.length() > 0 ? ", " : "").append(name);
                }
            }
            treeCreatable = l.size();
            skippedNoClient = skipped;
            allSkills = r;
            try {
                dfhost.HostBridge.hostLog("[maxout] " + r.size() + " of " + l.size() + " creatable skills / spells have a client definition in "
                        + new java.io.File(CLIENT_SKILL_DIR).getAbsolutePath() + "; " + skipped + " are never granted (e.g. " + ex + ")");
            } catch (Throwable e) {
            }
        }
        return allSkills;
    }

    static Map skills(beo body) {
        return body.aty().bWP();
    }

    /** Result of pass 1: skills / spells added, skills below their cap, attributes raised. */
    static final class Start {
        int added, low, attrs, otherRace;

        boolean changed() {
            return added > 0 || low > 0 || attrs > 0;
        }

        public String toString() {
            return "adding " + added + " skills / spells, " + low + " below their cap, " + attrs + " attributes raised"
                    + (otherRace > 0 ? ", " + otherRace + " other-race racials skipped" : "");
        }
    }

    /** Pass 1 (see the header). Call pass 2 ({@link #finish}) about 3 s later when {@link Start#changed()}. */
    static Start start(beo body) {
        Start s = new Start();
        Map have = skills(body);
        List<amg> add = new ArrayList<amg>();
        int race = body.br();
        for (amg a : allSkills()) {
            if (have.containsKey(Integer.valueOf(a.SkillType))) continue;
            // [racials 2026-10-24] the game's training rules: a racial (s_Alfar Cunning, s_Orkish Toughness ...) needs the race
            // resource (r_Alfar, r_Orks ...); lji.cm checks only those resource requirements, so other races' racials are skipped.
            if (!lji.cm(race, a.SkillType)) {
                s.otherRace++;
                continue;
            }
            add.add(a);
        }
        for (int id : DfAttributesCommand.IDS) {
            efr a = body.aup().jt(id);
            if (!(a instanceof cbw)) continue;
            float hi = ((cbw) a).abn();
            if (hi > 0 && a.aBS() < hi - 0.001f) {
                a.cL(hi);
                s.attrs++;
            }
        }
        if (!add.isEmpty()) {
            exv md = body.getMessageDelegator();
            afn m = (afn) md.a(9235, body.getGUID(), body.getGUID().getOSGUID());
            m.bt = lmr.lnU;
            m.SourceObjectGUID = body.getGUID();
            m.TargetObjectGUID = body.getGUID();
            m.apl = add.toArray(new amg[add.size()]);
            m.apm = true;
            md.w(m);
        }
        s.added = add.size();
        s.low = lowSkills(body);
        return s;
    }

    /** Skills (with an advancement rate) below their own cap. */
    static int lowSkills(beo body) {
        int n = 0;
        for (Object o : skills(body).values()) {
            kor k = (kor) o;
            if (k.getAdvancementRate() > 0f && k.NM() < k.cdx() - 0.001f) n++;
        }
        return n;
    }

    /** Pass 2: every skill to its cap (skill_set_level_for_all), then full Health / Stamina / Mana. Returns a summary. */
    static String finish(beo body) {
        int lowBefore = lowSkills(body);
        if (lowBefore > 0) {
            exv md = body.getMessageDelegator();
            hhh h = (hhh) md.a(4624, body.getGUID(), body.getGUID());
            h.ConfigType = 9;            // skill_set_level_for_all: every skill to its own cap
            h.SkillLevel = 100f;
            md.w(h);
        }
        String ext = extensions(body);
        heal(body);
        int skills = 0, spells = 0;
        for (Object o : skills(body).values()) {
            kor k = (kor) o;
            skills++;
            if (k.cdA() != null && k.cdA() != spenefett.gamelogic.framework.object.skill.SFSkillConstants$MagicSkillCategoryTypes.CATEGORY_UNDEFINED) spells++;
        }
        return skills + " skills, " + spells + " spells (of " + allSkills().size() + " in the tree), attributes max"
                + (lowBefore > 0 ? ", " + lowBefore + " were below their cap before the level pass" : "") + ext;
    }

    /**
     * [skill extensions 2026-10-24, notes/skill_extensions.md] The max-out no longer grants skill extensions: players pick them in the
     * Skill Extensions window (DfSkillExt, "!ext"). Earlier max-outs granted Double Jump on s_Melee Skills and Side Step on the
     * PARENT s_Weapon Skills (a bypass of the game's one-of-two rule); DfSkillExt.normalize removes extensions the game's data does
     * not define on a skill (that Side Step) through the game's remove path. Double Jump stays (a legal pick).
     */
    static String extensions(beo body) {
        try {
            int n = DfSkillExt.normalize(body);
            return n > 0 ? ", skill extensions: " + n + " removed (not allowed on that skill)" : "";
        } catch (Throwable e) {
            return ", skill extensions: normalize failed: " + e;
        }
    }

    /** Health / Mana / Stamina to their maximum. */
    static void heal(beo body) {
        for (int i = 0; i < VITALS.length; i++) {
            efr a = body.aup().jt(VITALS[i]);
            if (a instanceof cbw) a.cL(((cbw) a).abn());
        }
    }
}
