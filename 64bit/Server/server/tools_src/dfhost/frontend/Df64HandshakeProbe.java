package dfhost.frontend;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;

/**
 * rebuild64 private-stack smoke probe (2026-10-24): one transport-level login against the PRIVATE Frontend on 127.0.0.1
 * (Initialize 2000 -> 2007 -> 2009/2010 -> 2008 -> RC4+QuickLZ ping -> 4 x FileKey 2011), using the shared dev password
 * read from the file given as argument, normally <DFI_SECRETS_DIR>\df64_dev_password.txt (never printed). Lobby M = 0 (creation login, no character).
 * <pre>java -cp classes;probe_classes;test1048.jar dfhost.frontend.Df64HandshakeProbe PORT NAME PASSWORDFILE</pre>
 */
public final class Df64HandshakeProbe {
    public static void main(String[] a) throws Exception {
        int port = Integer.parseInt(a[0]);
        String name = a[1];
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(a[2]), "UTF-8"));
        String pw = r.readLine().trim();
        r.close();
        SelfTest.Login l = SelfTest.login(port, name, pw, 0);
        if (l.resp == null) {
            System.out.println("PROBE FAIL: no 2008 (fatal=" + l.fatal + ")");
            System.exit(1);
        }
        System.out.println("PROBE 2008: cipher=" + (l.resp.rabbit() ? "Rabbit" : "RC4") + " text='" + l.resp.text
                + "' @0x30 clientNodeId=" + l.resp.clientNodeId + " @0x34=" + l.resp.value34 + " @0x38=" + l.resp.value38
                + " fileKeys=" + l.fileKeys);
        dfhost.net.Record x;
        int n = 0;
        long end = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < end && (x = SelfTest.nextApp(l.c, 500)) != null) {
            System.out.println("PROBE app record type=" + x.type + " len=" + x.payload.length);
            if (++n >= 10) break;
        }
        System.out.println(l.fileKeys == 4 ? "PROBE OK" : "PROBE PARTIAL");
        System.exit(0);
    }
}
