/*
 * [tester token 2026-10-24, notes/tester_token.md] The alpha "Tester's Token" (r_Testers Token, 104400; data: Source/tools/tester_token_data.py).
 *
 *  * GIVEN to every NEW character: the token is appended to the game's own new-character equipment ("new_char" SFUserEquipment of the
 *    GameLogic configuration, hsj.bwo()), which flp.b gives exactly once, when a character has no saved inventory yet. Switch: giveNew
 *    (default true). Toggled at runtime through the properties file (no restart).
 *  * GM: "!testertoken <First Last>" (GM tier, /testertoken with the New UI) gives one to an online player; "/give "r_Testers Token" <First Last>"
 *    works too. "!testertoken" alone shows the state.
 *  * BOUND: the item sits under r_Traderoute Items, so the game's own lft.Km rule applies on the server (and in the client): it cannot be
 *    dropped / destroyed, moved into a bank, trade, vendor or another container outside the backpack / paperdoll, and it stays on the body
 *    at death (never in the corpse). The game answers a refused move with NOTIFICATION_INVENTORY_ITEM_NON_LOOTABLE.
 *  * USE (double-click = s_Use Item -> ldl -> 9239 ghu -> yr; the patched yr calls {@link #onUse} first, Source/tools/classpatch/PatchYrTesterToken.java):
 *      1. checks: the token is in the user's own inventory, not locked, not already being used (spam clicks), not in the ledger as used;
 *         the bank object exists and is not full; else the token is kept and the player is told why;
 *      2. ledger line USED (data/tester_token_ledger.txt, flushed + synced before anything is given; a token GUID found there as USED / DONE
 *         is never redeemed again - even after a crash rolled the character back);
 *      3. max-out pass 1 (DfMaxOut.start) and 1,000,000 r_Gold created in the character's BANK (the game's equipment creator 9229 with the
 *         bank object as target - beo's own /equip creation, like /give);
 *      4. tick: pass 2 after 3 s (DfMaxOut.finish); as soon as the bank holds the gold (bank gold >= before + amount) the token is removed
 *         (gxu.it, synchronous) and DONE is written, one GL log line "[testertoken] USED ...". If the gold has not arrived after 15 s the
 *         token is KEPT, the ledger says FAILED (the token may be used again) and the player is told. No gold without the token going, no
 *         token loss without the gold.
 * Switches (System property dfhost.testerToken.<key> or the file dfhost.testerToken.file, default ../tester_token.properties = data/ on the
 * live layout; the file wins and is re-read when it changes): giveNew=true|false, use=true|false, gold=1000000. Ledger: dfhost.testerToken.ledger
 * (default ../tester_token_ledger.txt). Log tag [testertoken] in the GL host log.
 */
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import spenefett.util.SFGUID;

public final class DfTesterToken {
    private DfTesterToken() {
    }

    public static final String RESOURCE = "r_Testers Token";
    static final String NAME = "Tester's Token";
    static final long MAX_PASS_MS = 3000, VERIFY_MS = 15000;

    // ------------------------------------------------------------------ config

    static boolean giveNew = true, useOn = true, testNoGold = false;   // testNoGold: TEST ONLY - skip the gold creation (exercises the FAILED path)
    static int gold = 1000000;
    static String file = System.getProperty("dfhost.testerToken.file", "../tester_token.properties");
    static String ledgerFile = System.getProperty("dfhost.testerToken.ledger", "../tester_token_ledger.txt");
    static long fileStamp = -1, nextFileCheck = 0;

    static boolean bool(Properties p, String k, boolean def) {
        String v = p.getProperty(k, System.getProperty("dfhost.testerToken." + k));
        return v == null ? def : !"false".equalsIgnoreCase(v.trim());
    }

    static void readConfig(boolean force) {
        File f = new File(file);
        long st = f.exists() ? f.lastModified() : 0;
        if (!force && st == fileStamp) return;
        fileStamp = st;
        Properties p = new Properties();
        if (st != 0) {
            try {
                FileInputStream in = new FileInputStream(f);
                try { p.load(in); } finally { in.close(); }
            } catch (Exception e) {
                log("could not read " + f + ": " + e);
            }
        }
        giveNew = bool(p, "giveNew", true);
        useOn = bool(p, "use", true);
        testNoGold = bool(p, "testNoGold", false);
        try {
            gold = Integer.parseInt(p.getProperty("gold", System.getProperty("dfhost.testerToken.gold", "1000000")).trim());
        } catch (NumberFormatException e) {
            gold = 1000000;
        }
        if (gold < 0) gold = 0;
        log("config (" + (st != 0 ? f.getPath() : "no file " + f.getPath() + ", -D / defaults") + "): giveNew=" + giveNew + " use=" + useOn + " gold=" + gold
                + (testNoGold ? " testNoGold=true (TEST: no gold is created)" : ""));
    }

    // ------------------------------------------------------------------ state

    static int tokenType = -2, goldType = -2;
    static boolean newCharDone = false;      // the new_char list matches giveNew
    static int used = 0, failed = 0, refused = 0, givenByGm = 0;

    static final class Pending {
        String key, who;
        int m;
        SFGUID token;
        beo body;
        gxu bank;
        int bankBefore;
        long at, maxAt;
        boolean maxPending;
        String maxStart, done;
        int bankAfter;
    }

    static final Map<String, Pending> pending = new LinkedHashMap<String, Pending>();
    static final Map<String, String> ledger = new HashMap<String, String>();   // token key -> USED / DONE / FAILED
    static boolean ledgerLoaded = false;

    static int tokenType() {
        if (tokenType == -2) tokenType = hsj.bvJ().getType(RESOURCE);
        return tokenType;
    }

    static int goldType() {
        if (goldType == -2) goldType = hsj.bvJ().getType("r_Gold");
        return goldType;
    }

    /** node-independent key of an item GUID: object space . object */
    static String key(SFGUID g) {
        return g.getObjectSpaceGUID() + "." + g.getObjectGUID();
    }

    static void log(String s) {
        try {
            dfhost.HostBridge.hostLog("[testertoken] " + s);
        } catch (Throwable t) {
            dkh.c(3, "DfTesterToken", s);
        }
    }

    static void loadLedger() {
        if (ledgerLoaded) return;
        ledgerLoaded = true;
        File f = new File(ledgerFile);
        if (!f.exists()) return;
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                for (String l; (l = r.readLine()) != null;) {
                    String[] w = l.trim().split("\\s+");
                    if (w.length >= 3) ledger.put(w[2], w[1]);
                }
            } finally {
                r.close();
            }
            log("ledger " + f.getPath() + ": " + ledger.size() + " token(s) known");
        } catch (Exception e) {
            log("could not read the ledger " + f + ": " + e);
        }
    }

    /** One ledger line, flushed and synced. false = could not be written. */
    static boolean ledger(String status, String key, String rest) {
        try {
            File f = new File(ledgerFile);
            FileOutputStream o = new FileOutputStream(f, true);
            try {
                String t = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'").format(new java.util.Date(System.currentTimeMillis() - java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis())));
                o.write((t + " " + status + " " + key + " " + rest + "\n").getBytes("UTF-8"));
                o.flush();
                o.getFD().sync();
            } finally {
                o.close();
            }
            ledger.put(key, status);
            return true;
        } catch (Exception e) {
            log("LEDGER WRITE FAILED (" + status + " " + key + " " + rest + "): " + e);
            return false;
        }
    }

    // ------------------------------------------------------------------ new characters (the game's new_char equipment list)

    static void syncNewChar() {
        try {
            Map m = hsj.bwo();
            int t = tokenType();
            if (m == null || t <= 0) {
                if (!newCharDone) log("the item " + RESOURCE + " is not in the resource tree - nothing is given to new characters");
                newCharDone = true;
                return;
            }
            ft[] cur = (ft[]) m.get("new_char");
            List<ft> l = new ArrayList<ft>();
            boolean had = false;
            if (cur != null) for (ft f : cur) {
                if (f != null && f.ResourceType == t) had = true;
                else if (f != null) l.add(f);
            }
            if (giveNew) {
                ft f = new ft();
                f.ResourceType = t;   // one, not attached, group 0 (like r_Leafblade's entry)
                f.jW = 1;
                l.add(f);
            }
            if (had != giveNew) {
                m.put("new_char", l.toArray(new ft[l.size()]));
                log("new characters " + (giveNew ? "get" : "no longer get") + " a " + NAME + " (new_char equipment: " + l.size() + " item(s))");
            }
            newCharDone = true;
        } catch (Throwable e) {
            newCharDone = true;
            log("new_char equipment could not be changed: " + e);
        }
    }

    // ------------------------------------------------------------------ the use hook (patched yr.a(int, ayz) calls this first)

    /** Returns the message unchanged when it is not a Tester's Token use (the game goes on), or null when it was handled here
     *  (yr then ends the function object). Never throws. */
    public static ayz onUse(yr fo, int n, ayz msg) {
        try {
            if (msg == null || msg.caC() != 9239 || !(msg instanceof ghu)) return msg;
            int t = tokenType();
            if (t <= 0 || !msg.SourceObjectGUID.equalsObjectSpace(fo.GUID)) return msg;
            kof src = fo.MessageDelegator.br(msg.SourceObjectGUID);
            if (!(src instanceof beo)) return msg;
            beo body = (beo) src;
            gxu inv = (gxu) body.eR().rK();
            buk item = inv.e(((ghu) msg).hoB);
            if (item == null || item.br() != t) return msg;
            String r = use(body, inv, item);
            if (msg.Cq()) reply(fo, msg, r == null);
            return null;
        } catch (Throwable e) {
            log("use hook failed: " + e);
            return msg;
        }
    }

    static void reply(yr fo, ayz msg, boolean ok) {
        try {
            aw a = (aw) fo.MessageDelegator.a(9219, fo.GUID, msg.cC());
            a.bu = msg.bu;
            a.bt = msg.bt;
            a.bs = ok;
            fo.MessageDelegator.w(a);
        } catch (Throwable e) {
            log("reply failed: " + e);
        }
    }

    /** null = started; else the refusal text (already told to the player). */
    static String use(beo body, gxu inv, buk item) {
        jis pso = body.Kw();
        String who = pso == null ? String.valueOf(body.getGUID()) : pso.kQ();
        int m = body.getGUID().getObjectSpaceGUID();
        String k = key(item.getGUID());
        loadLedger();
        String why = null;
        String st = ledger.get(k);
        if (!useOn) why = "The " + NAME + " cannot be used on this server right now.";
        else if (pending.containsKey(k)) why = "Your " + NAME + " is already being used - one moment.";
        else if (busyChar(m)) why = "You are already using a " + NAME + " - one moment.";
        else if ("USED".equals(st) || "DONE".equals(st)) {
            // redeemed before (a crash / logout rolled the removal back): never a second time; the stale token goes away
            boolean gone = inv.ccX().ix(item.getGUID()) && inv.it(item.getGUID());
            refused++;
            log("REFUSED " + who + " (M=" + m + "): token " + k + " was already redeemed (" + st + ")" + (gone ? ", stale token removed" : ""));
            say(pso, "This " + NAME + " was already redeemed" + (gone ? " and has been removed" : "") + ". Ask a GM if something is missing.", true);
            return "redeemed";
        } else if (!inv.ccX().ix(item.getGUID())) why = "Your " + NAME + " is busy (an inventory action is in progress). Try again in a moment.";
        else if (body.KB()) why = "You cannot use the " + NAME + " right now.";
        gxu bank = null;
        hty bankObj = null;
        if (why == null) {
            arw s = body.yg();
            bankObj = s instanceof hnd ? ((hnd) s).bsI() : null;
            bank = bankObj == null || bankObj.eR() == null ? null : (gxu) bankObj.eR().rK();
            if (bank == null || goldType() <= 0) why = "Your bank is not available right now. Your " + NAME + " was not used; try again in a moment.";
            else if (gold > 0 && bank.ccW().aoX().size() >= 1990) why = "Your bank is full. Make room in your bank, then use the " + NAME + " again (it was not used).";
        }
        if (why != null) {
            refused++;
            say(pso, why, true);
            log("REFUSED " + who + " (M=" + m + ") token " + k + ": " + why);
            return why;
        }
        if (!ledger("USED", k, "M=" + m + " " + who.replace(' ', '_'))) {
            refused++;
            say(pso, "The " + NAME + " could not be used (server ledger error). It was not used; please tell a GM.", true);
            return "ledger";
        }
        Pending p = new Pending();
        p.key = k;
        p.who = who;
        p.m = m;
        p.token = item.getGUID();
        p.body = body;
        p.bank = bank;
        p.bankBefore = bank.ccY().sN(goldType());
        p.at = System.currentTimeMillis();
        pending.put(k, p);
        try {
            DfMaxOut.Start s = DfMaxOut.start(body);
            p.maxStart = s.toString();
            p.maxPending = true;
            p.maxAt = p.at + MAX_PASS_MS;
        } catch (Throwable e) {
            p.maxStart = "max-out pass 1 failed: " + e;
            log(who + ": " + p.maxStart);
        }
        if (gold > 0 && !testNoGold) {
            try {
                createIn(body, bankObj.getGUID(), goldType(), gold);
            } catch (Throwable e) {
                log(who + ": gold creation failed: " + e);   // the tick sees no gold and keeps the token
            }
        }
        say(pso, "Your " + NAME + " is working: every skill, spell and attribute goes to its maximum" + (gold > 0 ? " and " + money(gold) + " gold goes to your bank" : "") + ".", false);
        return null;
    }

    static boolean busyChar(int m) {
        for (Pending p : pending.values()) if (p.m == m) return true;
        return false;
    }

    /** beo's own item creation (the /equip path, as /give) into the object `target` (the bank object hty, or the player = backpack). */
    static void createIn(beo body, SFGUID target, int type, int qty) throws Exception {
        ft f = new ft();
        f.ResourceType = type;
        f.jW = qty;
        java.lang.reflect.Method cm = DfStaffCommands.createMethod(body);
        if (cm == null) throw new IllegalStateException("no item creation method on beo");
        cm.setAccessible(true);
        cm.invoke(body, new Object[] {target, new ft[] {f}, Boolean.FALSE, Boolean.FALSE});
    }

    // ------------------------------------------------------------------ tick (DfChatCommands.tick, GameLogic game thread)

    public static void tick() {
        long now = System.currentTimeMillis();
        if (now >= nextFileCheck) {
            nextFileCheck = now + 10000;
            boolean first = fileStamp == -1;
            boolean before = giveNew;
            readConfig(first);
            if (first) loadLedger();
            if (first || before != giveNew) newCharDone = false;
        }
        if (!newCharDone) syncNewChar();
        if (pending.isEmpty()) return;
        for (Iterator<Pending> it = pending.values().iterator(); it.hasNext();) {
            Pending p = it.next();
            try {
                if (step(p, now)) it.remove();
            } catch (Throwable e) {
                log(p.who + ": tick failed: " + e);
            }
        }
    }

    /** true = finished (removed from pending). */
    static boolean step(Pending p, long now) {
        boolean alive = p.body.Kw() != null && p.body.getMessageDelegator() != null;
        if (p.maxPending && !alive) {
            p.maxPending = false;
            p.maxStart += "; pass 2 skipped (the character left the world)";
        }
        if (p.maxPending && now >= p.maxAt && alive) {
            p.maxPending = false;
            try {
                p.maxStart += "; " + DfMaxOut.finish(p.body);
            } catch (Throwable e) {
                p.maxStart += "; pass 2 failed: " + e;
            }
        }
        int bankNow = -1;
        try {
            bankNow = p.bank.ccY().sN(goldType());
        } catch (Throwable e) {
        }
        boolean goldIn = gold <= 0 || (bankNow >= 0 && (long) bankNow >= (long) p.bankBefore + gold);
        if (goldIn && p.done == null) {
            // the gold is in the bank: the token goes in the same tick (the window in which a save could hold both is one tick)
            boolean removed = false;
            try {
                gxu inv = (gxu) p.body.eR().rK();
                if (inv.e(p.token) == null) removed = true;
                else if (inv.ccX().ix(p.token)) removed = inv.it(p.token);
            } catch (Throwable e) {
                log(p.who + ": token removal failed: " + e);
            }
            if (!removed && now - p.at < VERIFY_MS) return false;   // locked for a moment: try again next tick
            ledger("DONE", p.key, "M=" + p.m + " " + p.who.replace(' ', '_') + (removed ? "" : " token-not-removed"));
            p.done = "bank gold " + p.bankBefore + " -> " + bankNow + " (+" + gold + "); token " + (removed ? "removed" : "NOT removed (still blocked by the ledger)")
                    + " after " + (now - p.at) + " ms";
            p.bankAfter = bankNow;
        }
        if (p.done != null && !p.maxPending) {
            used++;
            log("USED by " + p.who + " (M=" + p.m + ") token " + p.key + ": " + p.maxStart + "; " + p.done + "; " + (now - p.at) + " ms");
            say(p.body.Kw(), "Your character is maxed out" + (gold > 0 ? " and " + money(gold) + " gold is in your bank (bank gold now " + money(p.bankAfter) + ")" : "")
                    + ". The " + NAME + " is used up. Have fun testing!", false);
            return true;
        }
        if (p.done != null) return false;   // waiting for the max-out level pass
        if (now - p.at >= VERIFY_MS) {
            failed++;
            ledger("FAILED", p.key, "M=" + p.m + " " + p.who.replace(' ', '_') + " bank " + p.bankBefore + "->" + bankNow);
            log("FAILED for " + p.who + " (M=" + p.m + ") token " + p.key + ": the gold did not arrive in the bank within " + (VERIFY_MS / 1000) + " s (bank gold "
                    + p.bankBefore + " -> " + bankNow + "); token KEPT; " + p.maxStart);
            say(alive ? p.body.Kw() : null, "The gold could not be put into your bank (is it full?). Your " + NAME + " was NOT used up - make room and use it again, or ask a GM.", true);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ GM command (!testertoken, registered by DfChatCommands)

    static final String[] DETAILS = {
            "/testertoken First Last   gives one " + NAME + " to an online player (also: /give \"r_Testers Token\" First Last)",
            "/testertoken              shows the state (new characters get one: giveNew; tokens used / failed)",
            "Double-clicking the token maxes the character (every skill, spell, attribute) and puts 1,000,000 gold in the bank; one use; bound (no drop / trade / bank / sell / loot)."};

    static void command(DfChatCommands.Ctx c) throws Exception {
        String who = c.rest(0);
        if (who.length() == 0) {
            c.say(NAME + ": new characters get one: " + giveNew + "; use enabled: " + useOn + "; gold per token: " + money(gold) + "; used " + used + ", failed " + failed
                    + ", refused " + refused + ", given by GMs " + givenByGm + (pending.isEmpty() ? "" : ", in progress " + pending.size()) + ".");
            c.say("Usage: /testertoken <First Last>   (gives one token to an online player)");
            return;
        }
        int t = tokenType();
        if (t <= 0) {
            c.error("The item " + RESOURCE + " is not in this server's data.");
            return;
        }
        jis target = DfChatCommands.norm(who).equalsIgnoreCase(DfChatCommands.norm(c.pso.kQ())) ? c.pso : DfChatCommands.findPlayer(who);
        if (target == null) {
            c.error("No player '" + (who.length() > 40 ? who.substring(0, 40) : who) + "' is online on this server node (spell the name as First Last).");
            return;
        }
        beo body = DfChatCommands.body(target);
        if (body == null) {
            c.error(target.kQ() + " is not in the world right now.");
            return;
        }
        gxu inv = (gxu) body.eR().rK();
        int had = inv.ccY().sM(t);
        createIn(body, body.getGUID(), t, 1);
        givenByGm++;
        c.say("Gave a " + NAME + " to " + target.kQ() + (had > 0 ? " (they already had " + had + ")" : "") + ".");
        if (target != c.pso) DfChatCommands.say(target, c.pso.kQ() + " gave you a " + NAME + ". Double-click it in your backpack.", false);
        DfChatCommands.audit("/testertoken by " + c.pso.kQ() + " (level " + c.level + ", M=" + c.pso.getGUID().getObjectSpaceGUID() + ") to " + target.kQ() + " (M="
                + target.getGUID().getObjectSpaceGUID() + ")" + (had > 0 ? " had " + had : ""));
        log("given by " + c.pso.kQ() + " to " + target.kQ() + " (M=" + target.getGUID().getObjectSpaceGUID() + ")");
    }

    public static String report() {
        return "testertoken: giveNew=" + giveNew + " use=" + useOn + " gold=" + gold + " used=" + used + " failed=" + failed + " refused=" + refused + " gm=" + givenByGm
                + " pending=" + pending.size();
    }

    static void say(jis pso, String text, boolean error) {
        if (pso != null) DfChatCommands.say(pso, text, error);
    }

    static String money(long v) {
        return String.format("%,d", v);
    }
}
