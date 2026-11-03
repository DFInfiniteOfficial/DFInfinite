// override_ui (options audit, 2026-11-01): Options > Chat "Log all chat" (SFChatUIConfig GlobalLogging, hyu.bzs()).
// The jar showed and saved the checkbox but nothing ever read it, so ticking it did nothing. Now em (marked "chat log")
// hands every chat line it shows (not the history replayed at login, not the hidden "[xx] ..." machine lines) to line();
// while the option is on the line is appended to <client folder>\chatlogs\chat_<yyyy-MM-dd>.txt (UTF-8, one line per
// message, "[HH:mm:ss] text"). The client folder is the play folder, so with the launcher every server gets its own logs.
// Writing happens on a daemon thread (the GUI thread only queues), the file is opened for each batch and closed again.
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedList;

public final class DfChatLog {
    static final String DIR = "chatlogs";
    static final int MAX_QUEUE = 5000;

    private static final LinkedList queue = new LinkedList();   // String[] {file name, line}
    private static Thread writer;
    private static boolean failedLogged;

    private DfChatLog() {
    }

    /** em: a chat line was shown (GUI thread) */
    static void line(hyu cfg, avz e) {
        try {
            if (cfg == null || e == null || !cfg.bzs()) return;
            String text = e.blY != null ? e.blY : e.bD;
            if (text == null) return;
            text = text.replace('\r', ' ').replace('\n', ' ');
            long at = e.blX != 0L ? e.blX : System.currentTimeMillis();
            Date d = new Date(at);
            String day = new SimpleDateFormat("yyyy-MM-dd").format(d);
            String time = new SimpleDateFormat("HH:mm:ss").format(d);
            offer("chat_" + day + ".txt", "[" + time + "] " + text);
        } catch (Throwable t) {
            fail("chat log: " + t);
        }
    }

    static void offer(String file, String line) {
        synchronized (queue) {
            if (queue.size() >= MAX_QUEUE) queue.removeFirst();
            queue.addLast(new String[] {file, line});
            queue.notifyAll();
            if (writer == null) {
                writer = new Thread(new Runnable() {
                    public void run() {
                        DfChatLog.run();
                    }
                }, "DfChatLog");
                writer.setDaemon(true);
                writer.start();
            }
        }
    }

    static void run() {
        while (true) {
            LinkedList batch = new LinkedList();
            synchronized (queue) {
                while (queue.isEmpty()) {
                    try {
                        queue.wait();
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
                batch.addAll(queue);
                queue.clear();
            }
            write(batch);
        }
    }

    private static void write(LinkedList batch) {
        File dir = new File(System.getProperty("user.dir", "."), DIR);
        String open = null;
        OutputStream out = null;
        try {
            dir.mkdirs();
            while (!batch.isEmpty()) {
                String[] item = (String[])batch.removeFirst();
                if (!item[0].equals(open)) {
                    if (out != null) out.close();
                    out = new FileOutputStream(new File(dir, item[0]), true);
                    open = item[0];
                }
                out.write((item[1] + "\r\n").getBytes("UTF-8"));
            }
        } catch (Throwable t) {
            fail("chat log: cannot write to " + dir + ": " + t);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable t) {
                    // nothing more to do
                }
            }
        }
    }

    private static void fail(String msg) {
        if (failedLogged) return;
        failedLogged = true;
        try {
            dkh.c(4, "DfChatLog", msg);
        } catch (Throwable t) {
            System.out.println(msg);
        }
    }
}
