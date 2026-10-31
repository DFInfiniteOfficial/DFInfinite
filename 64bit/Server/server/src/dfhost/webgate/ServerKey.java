package dfhost.webgate;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * [server identity 2026-10-23, Source/notes/server_identity.md] THIS server's own signing key (Ed25519). Made automatically on
 * the first start (secrets/server_signing_key.json, {"seed": 64 hex, "public": 64 hex}, owner-only permissions) - no
 * operator ever handles it; back it up with the secrets folder. The web gate signs its content manifest (which names the
 * exact base manifest the server runs) with it; launchers 1.1.8+ remember the public key the first time a player joins this
 * server (trust on first use) and from then on accept only files signed by it. A NEW key (lost secrets folder, reinstall)
 * makes every launcher show "this server's identity changed" once.
 * The signature JSON is exactly Source/patcher/dfi_content.make_signature's ("dfi-sig-1") plus "public".
 */
public final class ServerKey {

    static final String SIG_FORMAT = "dfi-sig-1";

    final byte[] seed;
    final byte[] pub;
    final File file;

    private ServerKey(File file, byte[] seed) {
        this.file = file;
        this.seed = seed;
        this.pub = Ed25519.publicKey(seed);
    }

    /** The key in {@code f}, made (and saved, owner-only) when the file does not exist yet. */
    public static synchronized ServerKey loadOrCreate(File f) throws IOException {
        if (f.isFile()) {
            Object j = Json.parse(new String(AccountWeb.readAll(f), "UTF-8"));
            if (!(j instanceof Map) || ((Map<?, ?>) j).get("seed") == null) {
                throw new IOException("not a server signing key file: " + f);
            }
            ServerKey k = new ServerKey(f, Ed25519.unhex(String.valueOf(((Map<?, ?>) j).get("seed"))));
            Object pub = ((Map<?, ?>) j).get("public");
            if (pub != null && !Ed25519.hex(k.pub).equals(String.valueOf(pub))) {
                throw new IOException("server signing key file is damaged (public key does not match the seed): " + f);
            }
            return k;
        }
        byte[] seed = new byte[32];
        new SecureRandom().nextBytes(seed);
        ServerKey k = new ServerKey(f, seed);
        File dir = f.getAbsoluteFile().getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(("{\n \"note\": \"this server's own signing key (made automatically; keep it with the secrets backup)\",\n"
                    + " \"public\": \"" + Ed25519.hex(k.pub) + "\",\n \"seed\": \"" + Ed25519.hex(seed) + "\"\n}\n").getBytes("UTF-8"));
        } finally {
            out.close();
        }
        tmp.setReadable(false, false);
        tmp.setReadable(true, true);
        tmp.setWritable(false, false);
        tmp.setWritable(true, true);
        if (!tmp.renameTo(f)) {
            throw new IOException("cannot write " + f);
        }
        return k;
    }

    public String publicHex() {
        return Ed25519.hex(pub);
    }

    /** {"format":"dfi-sig-1","alg":"ed25519","key_id",..,"kind",..,"version",..,"sha256",..,"signed_at",..,"sig",..,"public",..} */
    public Map<String, Object> sign(byte[] data, String kind, String version) throws Exception {
        String sha = ClanWebHost.sha256Hex(data).toLowerCase(Locale.ROOT);
        String msg = SIG_FORMAT + "\nkind=" + kind + "\nversion=" + version + "\nsha256=" + sha + "\n";
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        String keyId = ClanWebHost.sha256Hex(pub).toLowerCase(Locale.ROOT).substring(0, 16);
        return Json.obj("format", SIG_FORMAT, "alg", "ed25519", "key_id", keyId, "kind", kind, "version", version, "sha256", sha,
                "signed_at", iso.format(new Date()), "sig", Ed25519.hex(Ed25519.sign(seed, msg.getBytes("UTF-8"))),
                "public", publicHex());
    }
}
