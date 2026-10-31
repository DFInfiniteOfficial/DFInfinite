// override_ui (proximity voice 2026-10-24, Source/notes/voice_chat.md): the game side of voice chat on the client.
//   * the push-to-talk action fti.dfVoicePtt ("Voice Push To Talk", default CAPS LOCK, rebindable in Options > Input like
//     every game action): held = talk. Ignored while a text field has the keyboard (DfTextFocus). When it is bound to Caps
//     Lock, the Caps Lock state Windows toggles on every press is put back OFF after the release, so chat typing is never
//     stuck in capitals (setting "keepCapsOff", default on).
//   * the server's machine lines "[voice] hello <host> <port> <M> <token hex> <range dm>" / "[voice] off" (hidden from the
//     chat, like [mapdots]) -> DfVoiceEngine.connect / close. The client asks with the hidden chat line "!voice hello" once
//     it is in the world (8 s after the first frame of a login) and again every 20 s until the server answered, so old
//     clients never get a line and a lost line heals itself.
//   * the per-character settings file dfvoice.txt (DfPrefsIO): on/off, voice volume, mic gain, microphone, muted players.
//   * frame(): called every frame by the HUD (DfUiVoiceHud, game thread).
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public final class DfUiVoice {
    static final String FILE = "dfvoice.txt";
    public static volatile boolean keepCapsOff = true;
    static String loadedFor;
    static long firstFrame, askedAt, saveDue, capsDue, ignoreUntil;
    static int asked;
    static amh hookedOn;
    static int frames;
    static boolean serverOff;
    static String lastLog = "";

    private DfUiVoice() {
    }

    static void log(String s) {
        try {
            dkh.c(3, "DfVoice", s);
        } catch (Throwable t) {
            System.out.println(s);
        }
    }

    // ---- the key -------------------------------------------------------------------------------------------------------

    static final fak PTT = new fak() {
        public void a(cef action, boolean down) {
            DfUiVoice.key(down);
        }
    };

    static void key(boolean down) {
        long now = System.currentTimeMillis();
        if (down) {
            if (now < ignoreUntil) return;                   // our own Caps Lock fix-up keystroke
            if (DfTextFocus.active()) return;                // typing: the key belongs to the text field
            if (!DfVoiceEngine.enabled) return;
        }
        DfVoiceEngine.key(down);
        if (!down && keepCapsOff && isCaps(binding())) capsDue = now + 60L;
    }

    /** the push-to-talk binding as the game writes it ("Keyboard:CAPITAL"), "" when unbound */
    static String binding() {
        try {
            amh a = amh.aHw;
            return a == null || a.cM() == null ? "" : hlw.binding(a.cM(), fti.dfVoicePtt);
        } catch (Throwable t) {
            return "";
        }
    }

    static boolean isCaps(String b) {
        return b != null && b.endsWith("CAPITAL");
    }

    /** the key's label for the HUD / window: "Caps", "V", "M4" ... */
    public static String keyLabel() {
        String b = binding();
        if (b.length() == 0) return "not bound";
        String l = DfUiKeys.label(b);
        return l.equals("Caps") ? "Caps Lock" : l;
    }

    /** Caps Lock back off (Windows toggled it on the press); our synthetic keystroke must not start talking */
    static void capsFix() {
        try {
            java.awt.Toolkit tk = java.awt.Toolkit.getDefaultToolkit();
            if (tk.getLockingKeyState(java.awt.event.KeyEvent.VK_CAPS_LOCK)) {
                ignoreUntil = System.currentTimeMillis() + 400L;
                tk.setLockingKeyState(java.awt.event.KeyEvent.VK_CAPS_LOCK, false);
            }
        } catch (Throwable t) {
            if (!lastLog.equals("caps")) log("voice: Caps Lock state cannot be reset here: " + t);
            lastLog = "caps";
        }
    }

    // ---- the server's lines ----------------------------------------------------------------------------------------------

    /** em.a: true when the notification was a "[voice] ..." machine line (read here, never shown) */
    static boolean fromChat(avz e, boolean history) {
        if (e.blZ == null) return false;                    // only server notifications, never a player's chat line
        if (DfUiOcean.fromChat(e, history)) return true;    // [modern ocean 2026-10-28] an "[ocean] ..." machine line (hidden, 64-bit client -> native)
        String m = machine(e.bD);
        if (m == null) m = machine(e.blY);
        if (m == null && e.bma != null) {
            for (int i = 0; i < e.bma.length && m == null; i++) m = machine(e.bma[i]);
        }
        if (m == null) return false;
        if (!history) onLine(m);
        return true;
    }

    static String machine(Object o) {
        if (o == null) return null;
        String s = o.toString();
        int k = s.indexOf("[voice] ");
        return k < 0 ? null : s.substring(k + 8).trim();
    }

    /** one machine line (public: the simulator / tests feed it) */
    public static void onLine(String l) {
        String[] w = l.split("\\s+");
        if (w.length >= 6 && w[0].equals("hello")) {
            try {
                String host = w[1].equals("-") ? "127.0.0.1" : w[1];
                int port = Integer.parseInt(w[2]);
                int m = Integer.parseInt(w[3]);
                long tok = new java.math.BigInteger(w[4], 16).longValue();
                int range = Integer.parseInt(w[5]);
                serverOff = false;
                if (DfVoiceEngine.enabled) DfVoiceEngine.connect(host, port, m, tok, range);
            } catch (Throwable t) {
                log("voice: bad hello line '" + l + "': " + t);
            }
        } else if (w[0].equals("off")) {
            serverOff = true;
            DfVoiceEngine.close();
            DfVoiceEngine.status = "voice chat is off on this server";
        }
    }

    // ---- every frame (DfUiVoiceHud) --------------------------------------------------------------------------------------

    static void frame() {
        try { DfUiOcean.frame(); } catch (Throwable t) { }   // [modern ocean 2026-10-28] the "!ocean hello" request (64-bit client only)
        long now = System.currentTimeMillis();
        String key = hip.OO == null ? "" : hip.OO;
        if (!key.equals(loadedFor)) {                       // a new login: its settings, a new token
            if (loadedFor != null) {
                // [audit3 L2-04] never save here: DfPrefsIO.write resolves to the NEW character's folder, so save() wrote the
                // previous character's settings over the new one's file before load(). The old GUI's teardown
                // (DfUiVoiceHud.B() -> save()) and the 800 ms debounce already covered the old character.
                saveDue = 0;
                DfVoiceEngine.close();
            }
            loadedFor = key;
            load();
            firstFrame = now;
            askedAt = 0;
            asked = 0;
            serverOff = false;
        }
        amh a = amh.aHw;
        if (a != null && a != hookedOn) {
            try {
                a.gN.a(true, fti.dfVoicePtt, PTT);
                hookedOn = a;
            } catch (Throwable t) {
                hookedOn = a;                               // registered already (or no action system): do not retry every frame
                log("voice: push-to-talk hook: " + t);
            }
        }
        if (DfVoiceEngine.enabled && !serverOff && !DfVoiceEngine.connected() && now - firstFrame > 8000L
                && now - askedAt > (asked < 3 ? 20000L : 120000L)) {
            askedAt = now;
            asked++;
            try {
                a.d("say '!voice hello'", null, "");
            } catch (Throwable t) {
                // no chat yet: the next round
            }
        }
        if (++frames % 4 == 0) camera();
        if (capsDue != 0 && now >= capsDue) {
            capsDue = 0;
            capsFix();
        }
        if (saveDue != 0 && now >= saveDue) save();
    }

    /** the camera's right vector for left / right panning */
    static void camera() {
        try {
            lit l = DfAim.cameraManager();
            if (l == null || l.getMessageDelegator() == null) return;
            kof o = l.getMessageDelegator().br(bvd.cyr);
            if (!(o instanceof gqz)) return;
            jei r = ((gqz) o).getRotation();
            if (r == null) return;
            spenefett.util.SFVector3 f = r.cx(new spenefett.util.SFVector3(0.0f, 0.0f, 1.0f));
            double[] rv = DfShoulderMath.right(new double[]{f.x, f.y, f.z});
            DfVoiceEngine.rightX = rv[0];
            DfVoiceEngine.rightZ = rv[2];
        } catch (Throwable t) {
            // no camera: centre
        }
    }

    // ---- settings ----------------------------------------------------------------------------------------------------------

    static void changed() {
        saveDue = System.currentTimeMillis() + 800L;
    }

    /** voice on / off (the window's switch) */
    static void setEnabled(boolean on) {
        DfVoiceEngine.enabled = on;
        if (!on) {
            DfVoiceEngine.key(false);
            DfVoiceEngine.close();
        } else {
            askedAt = 0;
            asked = 0;
        }
        changed();
    }

    public static String write() {
        StringBuilder b = new StringBuilder("# Darkfall Infinite voice chat settings\n");
        b.append("enabled=").append(DfVoiceEngine.enabled ? 1 : 0).append('\n');
        b.append("volume=").append(DfVoiceEngine.outVolume).append('\n');
        b.append("micGain=").append(DfVoiceEngine.micGain).append('\n');
        b.append("input=").append(DfVoiceEngine.inputDevice).append('\n');
        b.append("keepCapsOff=").append(keepCapsOff ? 1 : 0).append('\n');
        synchronized (DfVoiceEngine.muted) {
            for (Iterator it = DfVoiceEngine.muted.iterator(); it.hasNext();) b.append("mute=").append(it.next()).append('\n');
        }
        return b.toString();
    }

    public static void read(String text) {
        DfVoiceEngine.enabled = true;
        DfVoiceEngine.outVolume = 100;
        DfVoiceEngine.micGain = 100;
        DfVoiceEngine.inputDevice = "";
        keepCapsOff = true;
        synchronized (DfVoiceEngine.muted) { DfVoiceEngine.muted.clear(); }
        if (text == null) return;
        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            int eq = l.indexOf('=');
            if (l.startsWith("#") || eq < 0) continue;
            String k = l.substring(0, eq).trim(), v = l.substring(eq + 1).trim();
            try {
                if (k.equals("enabled")) DfVoiceEngine.enabled = !v.equals("0");
                else if (k.equals("volume")) DfVoiceEngine.outVolume = clamp(Integer.parseInt(v), 0, 200);
                else if (k.equals("micGain")) DfVoiceEngine.micGain = clamp(Integer.parseInt(v), 0, 400);
                else if (k.equals("input")) DfVoiceEngine.inputDevice = v;
                else if (k.equals("keepCapsOff")) keepCapsOff = !v.equals("0");
                else if (k.equals("mute") && v.length() > 0) DfVoiceEngine.setMuted(v, true);
            } catch (NumberFormatException e) {
                // a bad value keeps the default
            }
        }
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static void load() {
        try {
            DfPrefsIO.Loaded l = DfPrefsIO.load(FILE, new DfPrefsIO.Parser() {
                public Object parse(byte[] data) throws Exception {
                    return new String(data, "UTF-8");
                }
            });
            read(l == null ? null : (String) l.tree);
        } catch (Throwable t) {
            read(null);
            log("voice: settings could not be read: " + t);
        }
    }

    static void save() {
        saveDue = 0;
        if (loadedFor == null) return;
        try {
            DfPrefsIO.write(FILE, write().getBytes("UTF-8"));
        } catch (Throwable t) {
            log("voice: settings not saved: " + t);
        }
    }

    /** the names for the mute list: everybody heard in the last 10 minutes + everybody muted */
    static List muteList() {
        List l = new ArrayList();
        List r = DfVoiceEngine.recent(600000L);
        for (int i = 0; i < r.size(); i++) l.add(((DfVoiceEngine.Speaker) r.get(i)).name);
        synchronized (DfVoiceEngine.muted) {
            for (Iterator it = DfVoiceEngine.muted.iterator(); it.hasNext();) {
                String n = (String) it.next();
                boolean has = false;
                for (int i = 0; i < l.size(); i++) if (((String) l.get(i)).equalsIgnoreCase(n)) has = true;
                if (!has) l.add(n);
            }
        }
        return l;
    }

    /** "/voice" (DfUiChatRoute) */
    static boolean isCommand(String line) {
        if (line == null) return false;
        String t = line.trim().toLowerCase();
        return t.equals("voice") || t.startsWith("voice ");
    }

    static boolean command(bcs ud, String line) {
        String t = line.trim().toLowerCase();
        if (t.equals("voice on")) setEnabled(true);
        else if (t.equals("voice off")) setEnabled(false);
        else DfUiVoiceWindow.toggle(ud);
        return true;
    }
}
