package dfhost.frontend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dfhost.net.Handshake;

/**
 * [account system 2026-10-21] Headless test of the shared accounts file: two (and, cross-process, three) {@link AccountStore}
 * instances on one file, as the Frontend, the web gate and AccountTool use it. Checks live reload, identity of live Account
 * objects, case-insensitive names, no lost updates under concurrent writers (same JVM and a second JVM), kept unknown keys,
 * same-length hand edits, and the dirty merge after a failed save. Exit code 0 = all OK.
 * <pre>java -cp "Source/server_host/classes;Build/All/test1048.jar" dfhost.frontend.AccountReloadTest</pre>
 */
public final class AccountReloadTest {

    private static int failures = 0, passes = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (ok) {
            passes++;
        } else {
            failures++;
        }
    }

    private static String read(File f) throws Exception {
        return new String(AccountStore.readFileBytes(f), "UTF-8");
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("--child")) {
            child(new File(args[1]), Integer.parseInt(args[2]));
            return;
        }
        File dir = new File(System.getProperty("java.io.tmpdir"), "accttest2_reload_" + System.currentTimeMillis());
        dir.mkdirs();
        File f = new File(dir, "accounts.properties");
        Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8");
        w.write("nextAccountId=2\nfoo.bar=kept\naccount.tester.id=1\naccount.tester.characters=50000\naccount.tester.accessLevel=16\n"
                + "account.tester.note=hand written\n");
        w.close();

        AccountStore fe = new AccountStore(f, 0);    // "the Frontend"
        AccountStore web = new AccountStore(f, 0);   // "the web gate"
        AccountStore.Account tester = fe.get("tester");
        check(tester != null && tester.owns(50000) && tester.accessLevel == 16, "Frontend store loads tester");

        // 1. registration in the web store is visible to the Frontend store without a restart
        Map<String, String> ex = new LinkedHashMap<String, String>();
        ex.put("email", "new@example.com");
        AccountStore.Account reg = web.register("NewGuy", "password1", ex);
        check(reg != null && reg.accountId == 2, "web store registers NewGuy as account 2");
        AccountStore.Account seen = fe.get("NewGuy");
        check(seen != null && fe.reloads() == 1, "Frontend store re-read the changed file (reloads=" + fe.reloads() + ")");
        check(seen != null && Handshake.secretFromPassword("password1").equals(seen.secret),
                "the Frontend sees the wire secret the handshake needs (HEX(SHA1(pw)))");
        check(seen != null && seen.verifyPassword("password1") && !seen.verifyPassword("password2"), "salted hash verifies");
        check(fe.get("newguy") == seen && fe.get("NEWGUY") == seen, "lookup ignores case (canonical name kept)");
        check(fe.get("tester") == tester, "the live Account object of tester survived the reload (sessions keep theirs)");
        check(web.register("newguy", "password9", null) == null && web.register("NEWGUY", "password9", null) == null,
                "a name that differs only in case is refused");
        check(fe.getOrCreate("NEWGUY", true) == seen, "getOrCreate with another case returns the existing account");

        // 2. Frontend adds a character, web changes the password: neither change is lost
        check(fe.addCharacter("NewGuy", 50005), "Frontend records character 50005 for NewGuy");
        check(web.get("NewGuy") != null && web.get("NewGuy").owns(50005), "web store sees the character");
        check(web.setPassword("NewGuy", "changed99"), "web store changes NewGuy's password");
        AccountStore.Account s2 = fe.get("NewGuy");
        check(s2 == seen && s2.verifyPassword("changed99") && Handshake.secretFromPassword("changed99").equals(s2.secret)
                && s2.owns(50005), "Frontend sees the new password and still has 50005 (same object)");

        // 3. interleaved writers without reads in between
        fe.addCharacter("tester", 50001);
        web.register("third_one", "abcdefgh", null);
        fe.addCharacter("tester", 50002);
        AccountStore c = new AccountStore(f, 0);
        AccountStore.Account ct = c.get("tester");
        check(ct.owns(50000) && ct.owns(50001) && ct.owns(50002) && c.get("third_one") != null && c.get("NewGuy").owns(50005),
                "a third store reads every change of both writers");
        String text = read(f);
        check(text.contains("account.NewGuy.email=new@example.com") && text.contains("account.tester.note=hand written")
                && text.contains("foo.bar=kept"), "unknown keys (email, a hand-written note, a top-level key) survive rewrites");
        check(!text.contains("password1") && !text.contains("changed99"), "no plain-text password in the file");
        Set<Integer> ids = new HashSet<Integer>();
        for (AccountStore.Account a : c.all()) {
            ids.add(a.accountId);
        }
        check(ids.size() == c.size() && c.size() == 3, "3 accounts, ids unique " + ids);

        // 4. same-length hand edit right after a write (same mtime tick possible): the CRC catches it
        fe.get("tester");   // Frontend store in sync with the file: stamp = current mtime + length
        int reloadsBefore = fe.reloads();
        long mt = f.lastModified();
        String edited = read(f).replace("account.third_one.accessLevel=0", "account.third_one.accessLevel=9");
        FileOutputStream o = new FileOutputStream(f);
        o.write(edited.getBytes("UTF-8"));
        o.close();
        f.setLastModified(mt);
        check(fe.get("third_one") != null && fe.get("third_one").accessLevel == 9
                && fe.reloads() == reloadsBefore + 1 && f.lastModified() == mt, "same-length hand edit with the old mtime is seen (CRC)");

        // 5. concurrent writers in one JVM: 40 characters vs 40 registrations
        final AccountStore t1 = new AccountStore(f, 0), t2 = new AccountStore(f, 0);
        final List<Throwable> errs = new ArrayList<Throwable>();
        Thread a = new Thread() {
            public void run() {
                try {
                    for (int i = 0; i < 40; i++) {
                        t1.addCharacter("tester", 60000 + i);
                    }
                } catch (Throwable e) {
                    errs.add(e);
                }
            }
        };
        Thread b = new Thread() {
            public void run() {
                try {
                    for (int i = 0; i < 40; i++) {
                        t2.register("thr_" + i, "password" + i, null);
                    }
                } catch (Throwable e) {
                    errs.add(e);
                }
            }
        };
        a.start();
        b.start();
        a.join();
        b.join();
        AccountStore v = new AccountStore(f, 0);
        int chars = 0, users = 0;
        for (int i = 0; i < 40; i++) {
            chars += v.get("tester").owns(60000 + i) ? 1 : 0;
            users += v.get("thr_" + i) != null ? 1 : 0;
        }
        check(errs.isEmpty() && chars == 40 && users == 40, "same-JVM concurrent writers: " + chars + "/40 characters, " + users
                + "/40 accounts, errors " + errs);

        // 6. a second JVM registers while this one adds characters (the OS file lock)
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        ProcessBuilder pb = new ProcessBuilder(java, "-Ddfhost.accttest2=1", "-cp", System.getProperty("java.class.path"),
                AccountReloadTest.class.getName(), "--child", f.getPath(), "40");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        for (int i = 0; i < 40; i++) {
            fe.addCharacter("tester", 70000 + i);
        }
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
        String line, last = "";
        while ((line = r.readLine()) != null) {
            last = line;
        }
        int rc = p.waitFor();
        AccountStore v2 = new AccountStore(f, 0);
        chars = 0;
        users = 0;
        for (int i = 0; i < 40; i++) {
            chars += v2.get("tester").owns(70000 + i) ? 1 : 0;
            users += v2.get("proc_" + i) != null ? 1 : 0;
        }
        check(rc == 0 && chars == 40 && users == 40, "cross-process writers: " + chars + "/40 characters, " + users
                + "/40 accounts from the child JVM (child: " + last + ")");
        check(fe.get("proc_39") != null && fe.get("tester").owns(70039), "the Frontend store sees the child's accounts live");

        // 7. a failed save keeps the change in memory and writes it at the next reload
        f.setReadOnly();
        boolean threw = false;
        try {
            fe.addCharacter("tester", 80000);
        } catch (java.io.IOException e) {
            threw = true;
        }
        check(threw && fe.get("tester").owns(80000), "save to a read-only file fails, the character stays in memory");
        f.setWritable(true);
        fe.reloadIfChanged();
        check(new AccountStore(f, 0).get("tester").owns(80000), "after the file is writable again the dirty change is saved");

        System.out.println(failures == 0 ? "ALL OK (" + passes + " checks)" : failures + " FAILED, " + passes + " passed");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void child(File f, int n) throws Exception {
        AccountStore s = new AccountStore(f, 0);
        int ok = 0;
        for (int i = 0; i < n; i++) {
            if (s.register("proc_" + i, "password" + i, null) != null) {
                ok++;
            }
        }
        System.out.println("child registered " + ok + "/" + n);
    }
}
