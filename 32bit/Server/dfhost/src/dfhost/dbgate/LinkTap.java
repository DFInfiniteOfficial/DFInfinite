package dfhost.dbgate;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import dfhost.frontend.Guid;
import dfhost.frontend.Msgs;
import dfhost.proxy.ProxyCodec;
import dfhost.proxy.ProxyTable;

/**
 * Verification aid: a transparent TCP relay for one {@link dfhost.cluster.NodeLink} hop that decodes and
 * logs every frame in both directions (e.g. put it between the gld and a GL to see 7183 cov / 7184 jdy /
 * 11059 ljo / 26881 jwd). Frames are forwarded unchanged.
 *
 * <pre>java -cp classes;test1048.jar dfhost.dbgate.LinkTap listen=31351 target=127.0.0.1:31350 name=gld-gl log=<game root>/data/tap.log</pre>
 */
public final class LinkTap {
    private final Msgs msgs;
    private final PrintWriter log;
    private final String name;

    private LinkTap(String name, String logFile) throws IOException {
        this.name = name;
        msgs = new Msgs(new ProxyCodec(ProxyTable.loadDefault()));
        log = new PrintWriter(new OutputStreamWriter(new FileOutputStream(logFile, true), "UTF-8"), true);
    }

    public static void main(String[] args) throws Exception {
        java.util.Map<String, String> a = new java.util.HashMap<String, String>();
        for (String s : args) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                a.put(s.substring(0, eq), s.substring(eq + 1));
            }
        }
        LinkTap t = new LinkTap(a.containsKey("name") ? a.get("name") : "tap", a.containsKey("log") ? a.get("log") : "tap.log");
        String[] hp = a.get("target").split(":");
        ServerSocket ss = new ServerSocket(Integer.parseInt(a.get("listen")));
        t.line("listening on " + a.get("listen") + " -> " + a.get("target"));
        while (true) {
            final Socket in = ss.accept();
            final Socket out;
            try {
                out = new Socket(hp[0], Integer.parseInt(hp[1]));
            } catch (IOException e) {
                t.line("target not reachable: " + e);
                in.close();
                continue;
            }
            in.setTcpNoDelay(true);
            out.setTcpNoDelay(true);
            t.pump(in, out, "A->B");
            t.pump(out, in, "B->A");
        }
    }

    private void pump(final Socket from, final Socket to, final String dir) {
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    DataInputStream in = new DataInputStream(new BufferedInputStream(from.getInputStream(), 65536));
                    DataOutputStream out = new DataOutputStream(new BufferedOutputStream(to.getOutputStream(), 65536));
                    while (true) {
                        int proxyId = in.readUnsignedShort();
                        int flags = in.readUnsignedByte();
                        long src = in.readLong(), dst = in.readLong();
                        int len = in.readInt();
                        byte[] p = new byte[len];
                        in.readFully(p);
                        out.writeShort(proxyId);
                        out.writeByte(flags);
                        out.writeLong(src);
                        out.writeLong(dst);
                        out.writeInt(len);
                        out.write(p);
                        out.flush();
                        String d;
                        try {
                            d = msgs.describe(msgs.decode(proxyId, p, src, dst));
                        } catch (Exception e) {
                            d = "(undecodable: " + e + ")";
                        }
                        line(dir + " " + msgs.name(proxyId) + " " + Guid.str(src) + " -> " + Guid.str(dst) + " " + DbGateHost.clip(d, 400));
                    }
                } catch (IOException e) {
                    line(dir + " closed: " + e);
                    try {
                        from.close();
                        to.close();
                    } catch (IOException ignored) {
                        // closing
                    }
                }
            }
        }, "tap-" + dir);
        th.setDaemon(false);
        th.start();
    }

    synchronized void line(String s) {
        log.println(new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " [" + name + "] " + s);
    }
}
