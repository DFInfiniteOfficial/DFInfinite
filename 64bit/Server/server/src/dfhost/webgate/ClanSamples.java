package dfhost.webgate;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Renders saved WebGate XML answers with {@link ClanHtml} into stand-alone HTML files (stylesheet inlined, brand art copied
 * next to them) plus an index.html that shows every page in a frame the size of the in-game window (490 x 480).
 *
 * <pre>
 * java -cp classes;test1048.jar dfhost.webgate.ClanSamples &lt;xml dir&gt; &lt;out dir&gt; [static dir]
 * </pre>
 *
 * Input: OWNER_REQUEST[_name].xml files - the live dumps ClanWebHost keeps in data/webgate_xml, or hand-made samples. The request
 * parameters come from a {@code <!-- params: WebGateRequest=6&RequestOwner=WRYIP&QuestFilter=0 -->} comment (the dumps carry one);
 * {@code page=nokey} / {@code page=error} render those pages instead.
 */
public final class ClanSamples {

    private ClanSamples() {
    }

    public static void main(String[] args) throws Exception {
        File in = new File(args.length > 0 ? args[0] : dfhost.Home.path("data/webgate_xml"));
        File out = new File(args.length > 1 ? args[1] : dfhost.Home.path("Source/server_host/webgate_samples"));
        File stat = new File(args.length > 2 ? args[2] : dfhost.Home.path("Source/server_host/webgate_static"));
        out.mkdirs();
        File so = new File(out, "static");
        so.mkdirs();
        File[] statics = stat.listFiles();
        if (statics != null) {
            for (File f : statics) {
                if (f.getName().endsWith(".png")) {
                    write(new File(so, f.getName()), ClanWebHost.readFile(f));
                }
            }
        }
        File[] files = in.listFiles();
        if (files == null) {
            System.err.println("no such directory: " + in);
            return;
        }
        Arrays.sort(files);
        StringBuilder idx = new StringBuilder();
        idx.append("<!DOCTYPE html>\n<html><head><meta http-equiv='Content-Type' content='text/html; charset=UTF-8'/><title>Web gate pages</title>")
                .append("<style>body{background:#111316;color:#e8ecf1;font-family:'Segoe UI',Tahoma,Arial,sans-serif;margin:20px;}h1{font-weight:normal;}")
                .append(".p{display:inline-block;vertical-align:top;margin:0 18px 22px 0;}.p div{font-size:12px;color:#9aa4b1;margin-bottom:5px;}")
                .append("iframe{width:490px;height:480px;border:1px solid #4a5260;border-radius:6px;background:#1a1d22;}a{color:#9cc3ff;}</style></head><body>")
                .append("<h1>Darkfall Infinite - journal and clan pages</h1><p>Each frame is the in-game window size (490 x 480). Rendered by ClanSamples from ")
                .append(ClanHtml.h(in.getPath())).append(".</p>");
        int n = 0;
        for (File f : files) {
            if (!f.getName().endsWith(".xml")) {
                continue;
            }
            String xml = new String(ClanWebHost.readFile(f), "UTF-8");
            Map<String, String> p = new LinkedHashMap<String, String>();
            int c = xml.indexOf("<!-- params:");
            if (c >= 0) {
                int e = xml.indexOf("-->", c);
                ClanWebHost.parseQuery(xml.substring(c + 12, e).trim(), p);
            }
            String base = f.getName().substring(0, f.getName().length() - 4);
            if (!p.containsKey("RequestOwner")) {
                p.put("RequestOwner", base.startsWith("WRYIP") ? ClanHtml.JOURNAL : ClanHtml.CLAN);
            }
            if (!p.containsKey("WebGateRequest")) {
                String[] parts = base.split("_");
                p.put("WebGateRequest", parts.length > 1 ? parts[1] : "1");
            }
            p.put("CharacterKey", "SAMPLE");
            String page = p.remove("page");
            String html;
            if ("nokey".equals(page)) {
                html = ClanHtml.noKeyPage();
            } else if ("error".equals(page)) {
                html = ClanHtml.errorPage("The clan server (WebGate node) did not answer within 20 s.", p);
            } else {
                html = ClanHtml.render(xml, p, "true".equals(p.remove("raw")));
            }
            html = standalone(html);
            write(new File(out, base + ".html"), html.getBytes("UTF-8"));
            idx.append("<div class='p'><div><a href='").append(base).append(".html'>").append(ClanHtml.h(base)).append("</a></div><iframe src='")
                    .append(base).append(".html'></iframe></div>");
            n++;
        }
        idx.append("</body></html>");
        write(new File(out, "index.html"), idx.toString().getBytes("UTF-8"));
        System.out.println("rendered " + n + " pages into " + out);
    }

    /** The page with its stylesheet inlined and the brand art taken from ./static. */
    static String standalone(String html) {
        int a = html.indexOf("<link rel='stylesheet'");
        if (a >= 0) {
            int b = html.indexOf("/>", a) + 2;
            html = html.substring(0, a) + "<style type='text/css'>" + ClanHtml.css() + "</style>" + html.substring(b);
        }
        return html.replace("src='/static/", "src='static/");
    }

    static void write(File f, byte[] b) throws IOException {
        OutputStream o = new FileOutputStream(f);
        try {
            o.write(b);
        } finally {
            o.close();
        }
    }

    static byte[] read(File f) throws IOException {
        InputStream i = new FileInputStream(f);
        try {
            byte[] b = new byte[(int) f.length()];
            int n = 0;
            while (n < b.length) {
                int r = i.read(b, n, b.length - n);
                if (r < 0) {
                    break;
                }
                n += r;
            }
            return b;
        } finally {
            i.close();
        }
    }
}
