package dfhost.webgate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The WebGate's response "compression" (ast.cH, SFWebGateRequestHandler): an LZW over characters whose output is a
 * comma-separated token list. A token is either a literal character (a one-character phrase) or "_n", the n-th phrase
 * added to the dictionary. The encoder adds phrase (current + next char) as "_n" every time it emits a token.
 *
 * Every handler whose bbc flag stays true (all but the start page, which only compresses when the request carries
 * ogb=true) wraps its XML this way: RootNode/RequestID + RootNode/Data (text = the token list).
 * Verified against a live reply of fin (2026-10-21): "60,63,120,109,108,32,..." decodes to "<?xml version=...".
 */
public final class Lzw {

    private Lzw() {
    }

    /** Exact copy of ast.cH (kept for the self-test; the game's own method is an instance method of an abstract class). */
    public static String encode(String string) {
        int n2 = 0;
        Map<String, String> map2 = new HashMap<String, String>();
        String string2 = "";
        StringBuffer stringBuffer = new StringBuffer();
        for (char c2 : string.toCharArray()) {
            String string3 = string2 + c2;
            if (!map2.containsKey(String.valueOf(c2))) {   // the original tests a Character key (never present): same effect
                map2.put("" + c2, String.valueOf((int) c2));   // String.valueOf(int): the literal token is the DECIMAL CHAR CODE
            }
            if (map2.containsKey(string3)) {
                string2 = string3;
                continue;
            }
            stringBuffer.append(map2.get(string2) + ",");
            map2.put(string3, "_" + n2++);
            string2 = "" + c2;
        }
        if (!string2.equals("")) {
            stringBuffer.append(map2.get(string2));
        }
        return stringBuffer.toString();
    }

    /**
     * Inverse of {@link #encode}. Tokens are separated by ','. A literal token is the decimal character code of a
     * one-character phrase (the decompiled source shows String.valueOf((Object)c2), but the output of the real method is
     * digits: 60,63,120 = "<?x"); "_n" is the n-th dictionary phrase.
     */
    public static String decode(String enc) {
        List<String> dict = new ArrayList<String>();
        StringBuilder out = new StringBuilder();
        String prev = null;
        int i = 0, n = enc.length();
        while (i < n) {
            int j = enc.indexOf(',', i);
            if (j < 0) {
                j = n;
            }
            String tok = enc.substring(i, j);
            i = j + 1;
            if (tok.length() == 0) {
                continue;
            }
            String cur;
            if (tok.charAt(0) == '_') {
                int idx = Integer.parseInt(tok.substring(1));
                if (idx < dict.size()) {
                    cur = dict.get(idx);
                } else if (idx == dict.size() && prev != null) {
                    cur = prev + prev.charAt(0);   // the KwKwK case
                } else {
                    throw new IllegalArgumentException("bad LZW reference " + tok + " at " + i);
                }
            } else {
                cur = String.valueOf((char) Integer.parseInt(tok));
            }
            if (prev != null) {
                dict.add(prev + cur.charAt(0));
            }
            out.append(cur);
            prev = cur;
        }
        return out.toString();
    }

    /** Self-test: encode/decode round trips. */
    public static void main(String[] args) {
        String[] samples = {
            "<RootNode><RequestID Value=\"12\"/><ObjectData><Players><Player><FullName>Aldric Venholm</FullName></Player></Players></ObjectData></RootNode>",
            "aaaaaaaaaaaaaaaaaaaaaaaa", "a,b,,c_1_2,_,", "TOBEORNOTTOBEORTOBEORNOT", "", "x", ",", "_", "_9",
            "<Motto>Death to all, always_1!</Motto><Motto>Death to all, always_1!</Motto>",
        };
        int fails = 0;
        for (String s : samples) {
            String enc = encode(s);
            String dec;
            try {
                dec = decode(enc);
            } catch (RuntimeException e) {
                dec = "EXCEPTION " + e;
            }
            boolean ok = s.equals(dec);
            System.out.println((ok ? "ok   " : "FAIL ") + s.length() + " chars -> " + enc.length() + " enc" + (ok ? "" : "  got: " + dec + "  enc: " + enc));
            if (!ok) {
                fails++;
            }
        }
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILURE(S)");
        System.exit(fails);
    }
}
