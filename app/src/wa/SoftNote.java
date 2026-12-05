package wa;

import com.nokia.mid.ui.SoftNotification;
import com.nokia.mid.ui.SoftNotificationListener;

/**
 * Status-area notification via Nokia UI API SoftNotification. Only loaded (by name) when that class exists on the
 * phone, so phones without it never touch this class.
 */
final class SoftNote implements Notifier, SoftNotificationListener {
    private WaMidlet m;
    private SoftNotification n;

    public void init(WaMidlet midlet) { m = midlet; }

    public void show(String title, String text) {
        try {
            if (n == null) { n = SoftNotification.newInstance(); n.setListener(this); }
            n.setText(text, title);
            n.post();
        } catch (Throwable e) { /* not supported after all */ }
    }

    public void clear() {
        try { if (n != null) n.remove(); } catch (Throwable e) { /* ignore */ }
    }

    public void notificationSelected(SoftNotification s) {
        if (m == null) return;
        if (MsgPopup.count() > 0) MsgPopup.popUp(m); else m.display.setCurrent(m.home());
    }

    public void notificationDismissed(SoftNotification s) {}
}
