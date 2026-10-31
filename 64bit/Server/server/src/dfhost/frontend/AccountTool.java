package dfhost.frontend;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;

/**
 * Command-line maintenance of the Frontend's accounts file (passwords are stored hashed, see {@link AccountStore}).
 *
 * <pre>
 * java -cp "Source/server_host/classes;Build/All/test1048.jar" dfhost.frontend.AccountTool [--file F] list
 *   ... create NAME [ACCESSLEVEL]            new account with the next AccountID (no password: -Ddfhost.password applies)
 *   ... set-password NAME                    reads the password from stdin (one line); never put it on the command line
 *   ... clear-password NAME                  back to the shared -Ddfhost.password
 *   ... verify NAME                          reads a password from stdin, prints OK / FAIL (exit 0 / 1)
 *   ... migrate                              just load + save: converts any legacy plain-text password= keys
 * </pre>
 * Default file: Source/server_host/accounts/accounts.properties of the install root (dfhost.Home; in the workspace
 * 64bit/Server/server/state/accounts/accounts.properties), or -Ddfhost.accountsFile.
 * The running Frontend reads the file only at its start: restart the frontend host after changing it
 * (stack.ps1 restart -Only frontend; it can be restarted alone).
 */
public final class AccountTool {

    public static void main(String[] args) throws Exception {
        String path = System.getProperty("dfhost.accountsFile", dfhost.Home.path("Source/server_host/accounts/accounts.properties"));
        int i = 0;
        if (args.length >= 2 && args[0].equals("--file")) {
            path = args[1];
            i = 2;
        }
        if (args.length <= i) {
            usage();
            System.exit(2);
        }
        String cmd = args[i];
        String name = args.length > i + 1 ? args[i + 1] : null;
        AccountStore store = new AccountStore(new File(path), 0);
        if (store.migratedOnLoad() > 0) {
            System.out.println("converted " + store.migratedOnLoad() + " plain-text password(s) to hashes in " + path);
        }
        if (cmd.equals("list")) {
            for (AccountStore.Account a : store.all()) {
                System.out.println(a);
            }
            System.out.println(store.size() + " account(s) in " + path);
        } else if (cmd.equals("migrate")) {
            store.save();
            System.out.println("saved " + path);
        } else if (cmd.equals("create") && name != null) {
            if (store.get(name) != null) {
                System.out.println("exists: " + store.get(name));
                System.exit(1);
            }
            AccountStore.Account a = store.getOrCreate(name, true);
            if (args.length > i + 2) {
                a.accessLevel = Integer.parseInt(args[i + 2]);
                store.save();
            }
            System.out.println("created " + a);
        } else if (cmd.equals("set-password") && name != null) {
            String pw = readLine("password for '" + name + "': ");
            if (pw == null || pw.length() == 0) {
                System.out.println("empty password refused");
                System.exit(1);
            }
            if (!store.setPassword(name, pw)) {
                System.out.println("no such account: " + name);
                System.exit(1);
            }
            System.out.println("password set (hashed) for " + store.get(name));
        } else if (cmd.equals("clear-password") && name != null) {
            if (!store.setPassword(name, null)) {
                System.out.println("no such account: " + name);
                System.exit(1);
            }
            System.out.println("own password removed for " + store.get(name));
        } else if (cmd.equals("verify") && name != null) {
            AccountStore.Account a = store.get(name);
            String pw = readLine("password for '" + name + "': ");
            boolean ok = a != null && a.verifyPassword(pw);
            System.out.println(ok ? "OK" : "FAIL");
            System.exit(ok ? 0 : 1);
        } else {
            usage();
            System.exit(2);
        }
    }

    private static String readLine(String prompt) throws Exception {
        if (System.console() != null) {
            char[] c = System.console().readPassword(prompt);
            return c == null ? null : new String(c);
        }
        BufferedReader r = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        return r.readLine();
    }

    private static void usage() {
        System.out.println("usage: AccountTool [--file accounts.properties] list | migrate | create NAME [ACCESS] | set-password NAME"
                + " | clear-password NAME | verify NAME   (passwords are read from stdin)");
    }
}
