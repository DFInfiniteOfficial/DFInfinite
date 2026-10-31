package dfhost.frontend;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;

import dfhost.net.Handshake;

/**
 * Headless unit test of {@link AccountStore} password hashing against a temp properties file. Exit code 0 = all OK.
 * java -cp "Source/server_host/classes;Build/All/test1048.jar" dfhost.frontend.AccountStoreTest
 */
public final class AccountStoreTest {

    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) {
            failures++;
        }
    }

    private static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) f.length()];
            int off = 0;
            while (off < b.length) {
                int n = in.read(b, off, b.length - off);
                if (n < 0) {
                    break;
                }
                off += n;
            }
            return new String(b, 0, off, "UTF-8");
        } finally {
            in.close();
        }
    }

    public static void main(String[] args) throws Exception {
        File f = File.createTempFile("accounts_test", ".properties");
        f.deleteOnExit();
        // 1. a legacy file: tester (no password, like the live one) and legacy with a plain-text password
        Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8");
        w.write("nextAccountId=3\n"
                + "account.tester.id=1\naccount.tester.characters=50000\naccount.tester.accessLevel=16\n"
                + "account.legacy.id=2\naccount.legacy.characters=\naccount.legacy.password=Hunter2!\n");
        w.close();

        AccountStore s = new AccountStore(f, 0);
        check(s.migratedOnLoad() == 1, "one legacy plain-text password converted on load");
        AccountStore.Account tester = s.get("tester");
        check(tester != null && tester.accountId == 1 && tester.owns(50000) && tester.accessLevel == 16,
                "tester keeps gP 1, character 50000, access 16");
        check(tester != null && !tester.hasPassword() && tester.secret == null,
                "tester has no own password (Frontend falls back to -Ddfhost.password as before)");
        AccountStore.Account legacy = s.get("legacy");
        check(legacy != null && legacy.hasPassword(), "legacy account has a hashed password");
        check(legacy != null && legacy.verifyPassword("Hunter2!"), "verifyPassword accepts the right password");
        check(legacy != null && !legacy.verifyPassword("hunter2!"), "verifyPassword rejects a wrong password");
        check(legacy != null && !legacy.verifyPassword(null), "verifyPassword(null) is false");
        check(legacy != null && legacy.secret != null && legacy.secret.equals(Handshake.secretFromPassword("Hunter2!")),
                "stored secret equals Handshake.secretFromPassword (the wire handshake still authenticates)");
        check(legacy != null && legacy.salt != null && legacy.salt.length() == 32, "16-byte salt");
        check(legacy != null && legacy.passwordHash != null && legacy.passwordHash.length() == 64, "SHA-256 hash is 32 bytes");

        String text = read(f);
        check(!text.contains("Hunter2!"), "plain text is gone from the file after the first load");
        check(!text.contains(".password="), "no password= key remains");
        check(text.contains("account.legacy.passwordHash=") && text.contains("account.legacy.salt=")
                && text.contains("account.legacy.secret="), "passwordHash, salt and secret keys written");
        check(text.contains("account.tester.characters=50000"), "tester row intact");

        // 2. reload: idempotent, nothing to migrate, same keys
        AccountStore s2 = new AccountStore(f, 0);
        check(s2.migratedOnLoad() == 0, "second load migrates nothing");
        AccountStore.Account l2 = s2.get("legacy");
        check(l2 != null && l2.verifyPassword("Hunter2!") && legacy.secret.equals(l2.secret)
                && legacy.passwordHash.equals(l2.passwordHash), "reload keeps hash, salt and secret");

        // 3. setPassword on tester, then clear
        check(s2.setPassword("tester", "newpass"), "setPassword tester");
        AccountStore.Account t2 = s2.get("tester");
        check(t2.verifyPassword("newpass") && t2.secret.equals(Handshake.secretFromPassword("newpass")), "tester verifies");
        check(!t2.salt.equals(l2.salt), "salts differ per account");
        String hashBefore = t2.passwordHash;
        s2.setPassword("tester", "newpass");
        check(!hashBefore.equals(t2.passwordHash) && t2.verifyPassword("newpass"),
                "re-setting the same password gives a new salt (hash changes, still verifies)");
        check(s2.setPassword("tester", null) && !s2.get("tester").hasPassword(), "clear-password");
        check(!s2.setPassword("nobody", "x"), "setPassword on an unknown account returns false");
        check(!read(f).contains("newpass"), "new password never written in plain text");

        // 4. toString never leaks
        check(!l2.toString().contains(l2.secret) && !l2.toString().contains(l2.passwordHash), "toString hides the keys");

        // 5. [audit3 L1-01] a character another account owns is never recorded for a second account
        check(s2.get("tester").owns(50000), "tester owns 50000 before the adoption attempt");
        String before5 = read(f);
        check(!s2.addCharacter("legacy", 50000), "addCharacter(legacy, 50000) refused (tester owns it)");
        check(!s2.get("legacy").owns(50000) && s2.ownerOf(50000) != null && "tester".equals(s2.ownerOf(50000).name),
                "legacy still does not own 50000; ownerOf(50000) is still tester");
        check(before5.equals(read(f)), "accounts file unchanged by the refused adoption");
        check(!new AccountStore(f, 0).get("legacy").owns(50000), "a fresh load agrees (no write happened)");
        check(s2.addCharacter("legacy", 50003) && s2.get("legacy").owns(50003), "an unowned character is still recorded");
        check(!s2.addCharacter("legacy", 50003), "recording it again is a no-op (false)");

        // 6. [audit3 L1-35] a same-length rewrite with an identical (old) mtime is still noticed by another store
        long t6 = System.currentTimeMillis() - 10000L;
        t6 -= t6 % 1000;   // whole seconds, as JDK 8 on Linux reports them
        check(f.setLastModified(t6), "mtime set back 10 s");
        AccountStore s6 = new AccountStore(f, 0);
        check(s6.get("legacy").verifyPassword("Hunter2!"), "second store reads the old password");
        long len6 = f.length();
        check(s2.setPassword("legacy", "Other1!x"), "first store changes legacy's password (same file length)");
        check(f.length() == len6, "file length unchanged by the rewrite");
        check(f.setLastModified(t6), "mtime forced back to the old second");
        check(s6.get("legacy").verifyPassword("Other1!x"), "second store reloads the same-length, same-mtime rewrite (CRC)");

        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
