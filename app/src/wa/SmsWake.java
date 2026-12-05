package wa;

import javax.microedition.io.Connector;
import javax.microedition.io.PushRegistry;
import javax.wireless.messaging.MessageConnection;

/**
 * Wake-up channel: the bridge sends a port-addressed data SMS when the phone stops confirming events. Registered
 * with the PushRegistry, so it launches the app even when it was closed or the phone rebooted; while the app runs,
 * this thread consumes those SMS and forces an immediate re-poll.
 */
final class SmsWake implements Runnable {
    private final WaMidlet m;
    private final int port;
    private volatile MessageConnection conn;
    private volatile boolean stopped;

    SmsWake(WaMidlet m, int port) { this.m = m; this.port = port; }

    static String url(int port) { return "sms://:" + port; }

    /** Registers the push connection once; returns false if the phone or user refuses. */
    static boolean register(WaMidlet m, int port) {
        try {
            String u = url(port);
            String[] have = PushRegistry.listConnections(false);
            for (int i = 0; i < have.length; i++) if (u.equals(have[i])) return true;
            PushRegistry.registerConnection(u, m.getClass().getName(), "*");
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** True when the app was just launched because a wake SMS arrived. */
    static boolean launchedByPush() {
        try { return PushRegistry.listConnections(true).length > 0; } catch (Throwable e) { return false; }
    }

    void start() { new Thread(this).start(); }

    void stop() {
        stopped = true;
        try { if (conn != null) conn.close(); } catch (Throwable e) { /* ignore */ }
    }

    public void run() {
        try {
            conn = (MessageConnection) Connector.open(url(port));
            while (!stopped) {
                conn.receive();
                m.wakeSignal();
            }
        } catch (Throwable e) {
            // port busy / no permission: the SMS text fallback still works
        } finally {
            try { if (conn != null) conn.close(); } catch (Throwable e) { /* ignore */ }
        }
    }
}
