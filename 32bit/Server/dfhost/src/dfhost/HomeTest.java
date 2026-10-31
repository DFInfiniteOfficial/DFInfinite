package dfhost;

/**
 * [audit3 W2-D] dfhost.home defaults: without the property the root is the workspace's 32bit/Client/Game (found from the
 * class location), and old-layout Source/... paths map to their workspace folders.
 * <pre>java -cp "classes;../../Client/Game/Build/All/test1048.jar" dfhost.HomeTest</pre> (exit 0 = all passed)
 */
public final class HomeTest {
    static int failed, passed;

    static void check(String what, String got, String want) {
        if (want.equals(got)) passed++;
        else { failed++; System.out.println("FAIL " + what + ": got '" + got + "' want '" + want + "'"); }
    }

    public static void main(String[] args) {
        if (System.getProperty(Home.PROPERTY) == null && Home.WORKSPACE != null) {
            String ws = Home.WORKSPACE, game = ws + "/32bit/Client/Game";
            check("ROOT", Home.ROOT, game);
            check("path", Home.path("data/frontend_host.log"), game + "/data/frontend_host.log");
            check("path(Source/server_host)", Home.path("Source/server_host/news.json"), ws + "/32bit/Server/dfhost/news.json");
            check("path(Source/notes)", Home.path("Source/notes/x.md"), ws + "/Research/Notes/notes/x.md");
            check("win", Home.win("data\\dev\\dfdata"), (game + "/data/dev/dfdata").replace('/', '\\'));
            check("win(null)", Home.win(null), game.replace('/', '\\'));
            check("ProxyTable.DEFAULT_CATALOG_DIR", dfhost.proxy.ProxyTable.DEFAULT_CATALOG_DIR, ws + "/32bit/Server/dfhost/catalog");
        }
        check("root(backslashes, trailing)", Home.root("D:\\work\\server\\UNSET_DEFAULT\\"), "D:/work/server/UNSET_DEFAULT");
        check("root(/opt/dfi/)", Home.root("/opt/dfi/"), "/opt/dfi");
        check("root(C:/)", Home.root("C:/"), "C:/");
        System.out.println("HomeTest: " + passed + " passed, " + failed + " failed (ROOT=" + Home.ROOT + ")");
        System.exit(failed == 0 ? 0 : 1);
    }
}
