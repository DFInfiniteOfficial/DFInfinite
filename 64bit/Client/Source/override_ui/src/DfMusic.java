// override_ui (music switch, 2026-10-31; the owner: "there is no way to turn off the in-game music"): the one music level
// every music stream of the client plays at.
//
// All client music is the game's streamed music player aih (request 1282, GUID cYX for the zone music that bg picks from
// xml-files/zones/env_music_settings.xml - the ElevenLabs world tracks replaced those OGGs in audio/ambience -, plus erm's
// own aih for the loading-screen tracks audio/dfui/loading/music_NN.ogg). aih asks level() instead of reading fvx.gVR.
// Sound effects / footsteps are 2D / 3D samples on the native mixer's sample groups (Options "Sound Effects Volume",
// laj -> microphone volume); the native mixer sends streams straight to the master voice, so that slider never reached
// the music and this switch never reaches the effects.
//
//   volume  = Options > Audio "Music Volume" (the game's MEMBER_AMBIENCE_VOLUME, 0..100, default 20) = fvx.gVR; saved by
//             the game in gui_manager_persistence.xml (AudioOptions) per user
//   enabled = Options > Audio "Music Enabled" / chat "/music on|off" (bare "/music" toggles); saved in the same file,
//             scope DfAudio, key MusicEnabled (absent = on)
//   preview = while Options > Audio is open the slider / checkbox are heard at once (DfMusicEdit); Apply keeps them,
//             Cancel / closing puts the saved values back
public final class DfMusic {
    public static final boolean DEF_ENABLED = true;
    /** the music on / off switch (read by aih on the game-logic tick) */
    public static volatile boolean enabled = DEF_ENABLED;
    /** Options > Audio open: the slider's live value (-1 = none) */
    static volatile int previewVolume = -1;
    /** Options > Audio open: the checkbox's live value (-1 = none, 0 off, 1 on) */
    static volatile int previewEnabled = -1;

    private DfMusic() {
    }

    /** 0..100: what every music stream plays at now (0 = silent) */
    public static int level() {
        int pv = previewVolume, pe = previewEnabled;
        return levelOf(pe < 0 ? enabled : pe == 1, pv >= 0 ? pv : fvx.gVR);
    }

    /** pure: the switch and the volume slider combined */
    static int levelOf(boolean on, int volume) {
        if (!on) return 0;
        return volume < 0 ? 0 : (volume > 100 ? 100 : volume);
    }

    static int clamp(int v) {
        return v < 0 ? 0 : (v > 100 ? 100 : v);
    }

    /** the saved / applied music volume into the game's own field (the ias route stays; this makes it certain) */
    static void volumeApplied(int volume) {
        fvx.gVR = clamp(volume);
    }

    static void preview(int volume, int on) {
        previewVolume = volume < 0 ? -1 : clamp(volume);
        previewEnabled = on < 0 ? -1 : (on != 0 ? 1 : 0);
    }

    static void endPreview() {
        previewVolume = -1;
        previewEnabled = -1;
    }

    /** amh.persistentPersist, scope DfAudio */
    static void persist(spenefett.util.SFPersistence p) {
        enabled = p.persist("MusicEnabled", p.isReading() ? DEF_ENABLED : enabled);
    }

    /** write gui_manager_persistence.xml now (the game itself writes it on logout / quit) */
    static void save() {
        try {
            amh g = amh.aHw;
            if (g != null) g.dfSaveManager();
        } catch (Throwable t) {
            dkh.c(4, "DfMusic", "music setting not saved: " + t);
        }
    }

    // ---- chat: /music on|off ------------------------------------------------------------------------------------------

    static boolean isCommand(String line) {
        if (line == null) return false;
        String t = line.trim().toLowerCase();
        return t.equals("music") || t.startsWith("music ");
    }

    /** pure: the switch after "/music ..." (current = the switch now); null = not understood */
    static Boolean parse(String line, boolean current) {
        String t = line.trim().toLowerCase();
        String arg = t.length() > 5 ? t.substring(5).trim() : "";
        if (arg.length() == 0 || arg.equals("toggle")) return Boolean.valueOf(!current);
        if (arg.equals("on") || arg.equals("1") || arg.equals("enable") || arg.equals("enabled")) return Boolean.TRUE;
        if (arg.equals("off") || arg.equals("0") || arg.equals("disable") || arg.equals("disabled") || arg.equals("mute")) return Boolean.FALSE;
        return null;
    }

    /** DfUiChatRoute: "/music", "/music on", "/music off"; always handled here (never sent to the server) */
    static boolean command(String line) {
        Boolean v = parse(line, enabled);
        if (v == null) {
            dkh.c(2, "DfMusic", "/music: use /music on or /music off");
            return true;
        }
        set(v.booleanValue());
        return true;
    }

    static void set(boolean on) {
        enabled = on;
        DfMusicEdit.liveChanged();   // an open Options > Audio window shows it too
        save();
        dkh.c(2, "DfMusic", "music " + (on ? "on" : "off") + " (volume " + clamp(fvx.gVR) + ")");
    }
}
