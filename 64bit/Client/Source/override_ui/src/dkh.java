/*
 * OVERRIDE COPY of Source/java_merged/dkh.java (the game logger, SFOut) for the admin menu, 2026-10-20:
 * one added line in c(int,String,String): every log call is also offered to dfadmin.LogTap (keeps level >= 4).
 * [2026-10-24] a static block plugs the /admin window into the New UI's chat routing (DfUiChatRoute.admin = DfAdminChatHook).
 */
/*
 * Decompiled with CFR 0.152.
 */
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.util.List;
import spenefett.util.SFOutSocket$OutSocketTypes;

public class dkh {
    public static final int etv = 0;
    public static final int VERBOSE = 1;
    public static final int INFO = 2;
    public static final int etw = 3;
    public static final int WARNING = 4;
    public static final int ERROR = 5;
    public static final int FATAL = 6;
    public static final String[] etx = new String[]{"Debug", "Verbose", "Info", "Notice", "Warning", "Error", "Fatal"};
    private lja ety = null;
    public static int etz = 0;
    private static final dkh etA = new dkh();
    private StringBuilder ecs = new StringBuilder();
    private cze axp = null;
    private hmb etB = null;
    private static final String etC = "\r\n";

    static {
        try {
            DfUiChatRoute.admin = new DfAdminChatHook();   // ADMIN MENU: /admin in the chat (opens for staff only, DfAdminHook.staff)
            DfUiChatRoute.adminFrame = DfAdminHook.FRAME;  // [one client 2026-10-31] access check + DfAdminEnv (Alt+F fly key, control file; GM / Admin only)
        } catch (Throwable t) {
            // never stop the logger's class init
        }
    }

    private dkh() {
    }

    public final void a(cze cze2) {
        this.axp = cze2;
    }

    public final void aqx() {
        if (this.etB == null) {
            this.etB = new hmb(20000, 10000);
            this.etB.bind();
            this.etB.log(0, "Modules::Application", "Instance ID");
        }
    }

    public final void a(SFOutSocket$OutSocketTypes sFOutSocket$OutSocketTypes) {
        if (this.etB == null) {
            this.etB = new hmb(sFOutSocket$OutSocketTypes);
            this.etB.bind();
            this.etB.log(0, "Modules::Application", "Instance ID");
        }
    }

    public final void aqy() {
        if (this.etB != null) {
            this.etB.close();
            this.etB = null;
        }
    }

    public static final dkh aqz() {
        return etA;
    }

    public static final int aqA() {
        return etz;
    }

    public static final void oc(int n2) {
        System.out.println("\n\n\n SFOut: Warning Level set to [" + etx[n2] + "]\n\n");
        etz = n2;
    }

    public static final void c(int n2, String string, String string2) {
        dfadmin.LogTap.onLog(n2, string, string2);   // ADMIN MENU: warnings/errors also go to the /admin window
        if (etz <= n2) {
            etA.f(n2, string, string2);
        }
    }

    public static final void a(boolean bl2, int n2, String string, String string2) {
        if (bl2) {
            dkh.c(n2, string, string2);
        }
    }

    public static final void print(String string) {
        dkh.c(0, "", string);
    }

    private final void f(int n2, String string, String string2) {
        if (!hip.iev) {
            return;
        }
        if (string2.length() > 2048) {
            System.out.println(string2);
        }
        if (this.etB != null) {
            this.etB.log(n2, string, string2);
            return;
        }
        if (this.axp != null) {
            if (etz <= n2) {
                this.axp.d(n2, string, string2);
            }
            if (this.ety != null && n2 > 3) {
                dst dst2 = new dst();
                dst2.hD(bvd.cUE);
                dst2.l(bvd.cUE);
                String string3 = kax.Gk(2);
                dst2.gX(string3);
                switch (n2) {
                    case 5: {
                        string2 = "# ERROR : " + string + ": " + string2;
                        break;
                    }
                    case 4: {
                        string2 = "#WARNING: " + string + ": " + string2;
                        break;
                    }
                    case 3: {
                        string2 = "#NOTICE : " + string + ": " + string2;
                        break;
                    }
                    case 2: {
                        string2 = "#INFO   : " + string + ": " + string2;
                        break;
                    }
                    case 1: {
                        string2 = "#VERBOSE: " + string + ": " + string2;
                        break;
                    }
                    default: {
                        string2 = "#DEBUG  : " + string + ": " + string2;
                    }
                }
                dst2.gY(string2);
                this.ety.c(dst2);
            }
            return;
        }
        if (etz <= n2) {
            switch (n2) {
                case 5: {
                    this.ecs.append("# ERROR : ");
                    break;
                }
                case 4: {
                    this.ecs.append("#WARNING: ");
                    break;
                }
                case 3: {
                    this.ecs.append("#NOTICE : ");
                    break;
                }
                case 2: {
                    this.ecs.append("#INFO   : ");
                    break;
                }
                case 1: {
                    this.ecs.append("#VERBOSE: ");
                    break;
                }
                default: {
                    this.ecs.append("#DEBUG  : ");
                }
            }
            this.ecs.append(string).append(": ").append(string2);
            if (n2 == 5) {
                System.err.println(this.ecs.toString());
                System.err.flush();
            } else {
                System.out.println(this.ecs.toString());
                System.out.flush();
            }
            this.ecs.setLength(0);
        }
    }

    public static final void log(String string, Throwable throwable) {
        StringWriter stringWriter = new StringWriter();
        PrintWriter printWriter = new PrintWriter(stringWriter);
        throwable.printStackTrace(printWriter);
        String string2 = stringWriter.toString();
        int n2 = 0;
        while (n2 < string2.length()) {
            int n3 = string2.indexOf(etC, n2);
            if (n3 == -1) {
                n3 = string2.length();
            }
            String string3 = string2.substring(n2, n3);
            dkh.c(5, string, string3);
            n2 = n3 + etC.length();
        }
    }

    public static final String a(String string, Throwable throwable) {
        Appendable appendable = new StringWriter();
        PrintWriter printWriter = new PrintWriter((Writer)appendable);
        throwable.printStackTrace(printWriter);
        String string2 = ((StringWriter)appendable).toString();
        appendable = new StringBuilder();
        int n2 = 0;
        while (n2 < string2.length()) {
            int n3 = string2.indexOf(10, n2);
            if (n3 == -1) {
                n3 = string2.length();
            }
            ((StringBuilder)appendable).append(string2.substring(n2, n3));
            ((StringBuilder)appendable).append("\n");
            n2 = n3 + 1;
        }
        return ((StringBuilder)appendable).toString();
    }

    public static final String b(Throwable throwable) {
        StackTraceElement[] stackTraceElementArray = throwable.getStackTrace();
        return stackTraceElementArray[0].getClassName() + ": " + stackTraceElementArray[0].getMethodName() + "() " + throwable.getCause();
    }

    public static final void od(int n2) {
        List list = kax.Gl(2);
        String string = "don't do this.";
        for (String string2 : (Iterable<String>)(list)) {   // raw collection: CFR artifact, same checkcast as the jar
            dkh.c(n2, string, string2);
        }
    }
}

