package dfhost.webgate;

/**
 * Starts a dfhost node host (dfhost.Main, mode 12 = WebGate, node 105) and creates the cluster Router right after the
 * Java game logic is up. HostBridge creates its Router lazily on the first message it sends; the WebGate module (fin)
 * sends nothing until a request arrives, so without this the host would never open its -Ddfhost.listenPort nor connect
 * to its -Ddfhost.peers (and the gld's 11053 fyh session keys could not reach it). Router.get() is the singleton
 * HostBridge later picks up, so nothing is created twice.
 *
 * java -Ddfhost.mode=12 -Ddfhost.nodeId=105 ... -cp classes;test1048.jar dfhost.webgate.WebGateMain
 */
public final class WebGateMain {

    private WebGateMain() {
    }

    public static void main(final String[] args) throws Exception {
        Thread host = new Thread(new Runnable() {
            public void run() {
                try {
                    dfhost.Main.main(args);
                } catch (Throwable t) {
                    System.err.println("WebGateMain: host ended: " + t);
                }
            }
        }, "dfhost-main");
        host.start();
        long delay = Long.getLong("dfhost.routerDelayMs", 6000L).longValue();
        Thread.sleep(delay);
        if (host.isAlive()) {
            dfhost.cluster.Router.get();
            dfhost.HostBridge.hostLog("WebGateMain: router created early (listen " + System.getProperty("dfhost.listenPort", "-")
                    + ", peers " + System.getProperty("dfhost.peers", "-") + ")");
        }
        host.join();
    }
}
