import sys
U=sys.argv[1]
def edit(f, a, b):
    p=U+'/'+f; s=open(p,encoding='utf-8',newline='').read()
    assert s.count(a)==1,(f,a)
    s=s.replace(a,b); open(p,'w',encoding='utf-8',newline='').write(s)
edit('em.java','''      if (DfUiParty.fromChat(var2, var1)) {''','''      if (DfUiArena.fromChat(var2, var1)) {
         return;                                   // [arena 2026-10-23] an "[arena] ..." machine line (arena servers only) - read, never shown or kept
      }
      if (DfUiParty.fromChat(var2, var1)) {''')
edit('DfUiSlash.java','''    static final String[] NAMES = {"attributes", "gmhelp", "gmcitybuild", "give", "unstuck", "citybuild", "partykick", "partyleader", "spawninfo"};
    static final int[] LEVELS = {15, 1, 15, 15, 0, 0, 0, 0, 15};''','''    static final String[] NAMES = {"attributes", "gmhelp", "gmcitybuild", "give", "unstuck", "citybuild", "partykick", "partyleader", "spawninfo", "arena", "ready"};
    static final int[] LEVELS = {15, 1, 15, 15, 0, 0, 0, 0, 15, 0, 0};   // [arena 2026-10-23] /arena, /ready: every player, ONLY on an arena server (DfUiArena.seen)''')
edit('DfUiSlash.java','''                if (accessLevel < LEVELS[i]) return null;''','''                if (accessLevel < LEVELS[i]) return null;
                if ((word.equals("arena") || word.equals("ready")) && !DfUiArena.seen) return null;   // not an arena server: the stock "unknown command"''')
edit('DfUiArena.java','''    public static volatile int lines = 0;''','''    public static volatile int lines = 0;
    /** [arena 2026-10-23] true once THIS server sent an "[arena] ..." line (only arena servers do): until then every arena hook
     *  is inert - no /arena or /ready, no change to the reagent / ammunition check (one client for every server) */
    public static volatile boolean seen = false;''')
edit('DfUiArena.java','''        if (w.length == 0) return;
        lines++;''','''        if (w.length == 0) return;
        lines++;
        seen = true;''')
edit('DfUiArenaRules.java','''        if (broken || c == null) return;''','''        if (broken || c == null || !DfUiArena.seen) return;   // [arena 2026-10-23] not an arena server: the game's own rule, untouched''')
