package wa;

import java.util.Vector;
import javax.microedition.io.PushRegistry;
import javax.microedition.lcdui.Alert;
import javax.microedition.lcdui.AlertType;
import javax.microedition.lcdui.ChoiceGroup;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Form;
import javax.microedition.lcdui.StringItem;
import javax.microedition.lcdui.TextBox;
import javax.microedition.lcdui.TextField;
import javax.microedition.lcdui.Ticker;
import javax.microedition.media.Manager;
import javax.microedition.midlet.MIDlet;

/**
 * WhatsApp for the Nokia 5800 XpressMusic, through nokia-bridge on the homelab Pi.
 * Screens: setup (pairing) → chats/calls → chat. A background thread long-polls the bridge for new messages and calls.
 */
public class WaMidlet extends MIDlet implements CommandListener, Runnable {
    static final String DEFAULT_SERVER = "http://wa.simpletools.in";
    static final int MAX_CALLS = 40;

    Display display;
    final Settings st = new Settings();
    private final Settings callStore = new Settings("wacalls");
    Api api;

    ChatList chatList;
    final Vector chats = new Vector();
    final Vector calls = new Vector();
    int missedCalls;
    ChatScreen open;                 // chat currently shown (null when on the list)
    final Vector contacts = new Vector();
    volatile boolean contactsLoading;
    private ContactsScreen contactsScreen;
    private Notifier notifier;       // status-area notification, if the runtime has one
    private SmsWake smsWake;
    private boolean launchedByPush;
    private volatile long loopAt;     // last time the poll loop made progress
    private volatile int loopGen;     // a restarted loop bumps this; older loops then exit
    static final int POLL_WAIT = 25;  // seconds; short enough for mobile NAT timeouts
    private volatile boolean polling;
    long cursor = -1;
    private long lastNotify;
    private String status = "";
    private boolean started;

    private final Command cPair = new Command("Pair", Command.OK, 1);
    private final Command cSave = new Command("Save", Command.OK, 1);
    private final Command cUnpair = new Command("Unpair phone", Command.SCREEN, 5);
    private final Command cBack = new Command("Back", Command.BACK, 2);
    private final Command cGo = new Command("Open chat", Command.OK, 1);
    private final Command cExit = new Command("Exit", Command.EXIT, 9);

    private Form setupForm, settingsForm;
    private TextField fServer, fCode, fName;
    private ChoiceGroup gAlerts, gBg, gSave, gRemind, gLayout;
    private TextBox newChatBox;

    // ------------------------------------------------------------------ lifecycle
    protected void startApp() {
        if (started) return; // returning from background
        started = true;
        display = Display.getDisplay(this);
        st.load();
        loadCalls();
        try {
            Class.forName("com.nokia.mid.ui.SoftNotification");
            notifier = (Notifier) Class.forName("wa.SoftNote").newInstance();
            notifier.init(this);
        } catch (Throwable e) { notifier = null; }
        cursor = st.getLong("cursor", -1);
        String jadServer = getAppProperty("WA-Server"); // optional override in the .jad
        if (jadServer != null && jadServer.trim().length() > 0 && st.get("server", null) == null) st.put("server", jadServer.trim());
        api = new Api(st.get("server", DEFAULT_SERVER), st.get("dev", ""), st.get("secret", ""), st.getLong("skew", 0));

        launchedByPush = SmsWake.launchedByPush();
        long due = st.getLong("alarmAt", 0);
        boolean byAlarm = due > 0 && Math.abs(System.currentTimeMillis() - due) < 3 * 60000L;
        st.put("alarmAt", 0);
        st.save();

        if (api.secret == null) {
            showSetup();
            String testCode = getAppProperty("WA-Test-Pair"); // emulator tests only: pair without touching the UI
            if (testCode != null && testCode.length() > 0) { fCode.setString(testCode); pair(); }
            return;
        }
        chatList = new ChatList(this);
        display.setCurrent(chatList);
        if (launchedByPush) { chatList.toast("New WhatsApp activity - checking..."); buzz(300); byAlarm = false; }
        if (byAlarm) new Thread(new Runnable() { public void run() { quickCheck(); } }).start();
        else boot();
    }

    protected void pauseApp() {}

    protected void destroyApp(boolean unconditional) {
        polling = false;
        if (smsWake != null) smsWake.stop();
        scheduleAlarm();
        st.put("cursor", cursor);
        st.save();
    }

    void exit() { destroyApp(true); notifyDestroyed(); }

    void hide() { display.setCurrent(null); } // S60: to the background, keeps polling

    /** Load chats, then keep a long-poll open for live events. */
    void boot() {
        new Thread(new Runnable() {
            public void run() {
                try { api.syncClock(); st.put("skew", api.skew); st.save(); } catch (Exception e) { /* offline: keep old skew */ }
                try {
                    Api.Resp r = api.get("/v1/status");
                    if (r.ok()) {
                        String n = Util.field(r.head(), 3);
                        if (n.length() > 0) st.put("me", n);
                        int port = Util.toInt(Util.field(r.head(), 5), 0);
                        if (port > 0) setupWake(port);
                        st.save();
                    }
                } catch (Exception e) { /* not important */ }
                loadChats();
                startPoller();
            }
        }).start();
    }

    /** Launched by the "check when closed" alarm: look for new messages, close again if there are none. */
    private void quickCheck() {
        int fresh = 0;
        try {
            api.syncClock();
            if (cursor >= 0) {
                Api.Resp r = api.get("/v1/poll?c=" + cursor + "&w=0");
                String[] ls = r.lines();
                if (r.code == 200 && ls.length > 0) {
                    for (int i = 1; i < ls.length; i++) {
                        String[] f = Util.fields(ls[i]);
                        String k = Util.field(f, 1);
                        if (("M".equals(k) && !"1".equals(Util.field(f, 5))) || "C".equals(k)) fresh++;
                    }
                }
            }
        } catch (Exception e) { /* offline: try again next alarm */ }
        if (fresh == 0) { exit(); return; }
        notifyMessage(fresh + " new WhatsApp notification" + (fresh == 1 ? "" : "s"), true);
        loadChats();
        startPoller();
    }

    private void scheduleAlarm() {
        int mins = st.getInt("bg", 0);
        if (mins <= 0 || api == null || api.secret == null) return;
        long at = System.currentTimeMillis() + mins * 60000L;
        try {
            PushRegistry.registerAlarm(getClass().getName(), at);
            st.put("alarmAt", at);
        } catch (Throwable e) { /* permission denied or unsupported */ }
    }

    // ------------------------------------------------------------------ setup / pairing
    private void showSetup() {
        setupForm = new Form("WhatsApp setup");
        setupForm.append(new StringItem(null, "Type the 8-letter pairing code from the server admin below (valid 10 min).\nHelp: open " + DEFAULT_SERVER + " in the phone browser."));
        fServer = new TextField("Server", st.get("server", DEFAULT_SERVER), 120, TextField.URL);
        fCode = new TextField("Pairing code", "", 12, TextField.ANY | TextField.INITIAL_CAPS_WORD);
        fName = new TextField("This phone", "Nokia 5800", 40, TextField.ANY);
        setupForm.append(fServer);
        setupForm.append(fCode);
        setupForm.append(fName);
        setupForm.addCommand(cPair);
        setupForm.addCommand(cExit);
        setupForm.setCommandListener(this);
        display.setCurrent(setupForm);
    }

    private void pair() {
        final String server = fServer.getString(), code = fCode.getString().trim().toUpperCase(), name = fName.getString();
        setupForm.setTicker(new Ticker("Pairing..."));
        new Thread(new Runnable() {
            public void run() {
                try {
                    api.setBase(server);
                    Api.Resp r = api.call("POST", "/v1/pair", Util.utf8(code + "\t" + name), false);
                    String[] h = r.head();
                    if (!r.ok()) { setupForm.setTicker(null); alert("Pairing failed", r.error(), setupForm); return; }
                    st.put("server", api.base);
                    st.put("dev", h[1]);
                    st.put("secret", h[2]);
                    st.put("cursor", -1);
                    st.save();
                    api = new Api(api.base, h[1], h[2], 0);
                    cursor = -1;
                    chatList = new ChatList(WaMidlet.this);
                    display.setCurrent(chatList);
                    boot();
                } catch (Exception e) {
                    setupForm.setTicker(null);
                    alert("Can't reach server", e.toString() + "\nCheck the address and that internet works.", setupForm);
                }
            }
        }).start();
    }

    // ------------------------------------------------------------------ chats
    void loadChats() {
        setStatus("Updating...");
        try {
            Api.Resp r = api.get("/v1/chats?n=60");
            if (!r.ok()) { setStatus(r.code == 503 ? "WhatsApp not linked on the server" : "Error " + r.error()); return; }
            String[] ls = r.lines();
            Vector fresh = new Vector();
            for (int i = 1; i < ls.length; i++) {
                String[] f = Util.fields(ls[i]);
                Chat c = new Chat(f[0], Util.field(f, 1));
                c.unread = Util.toInt(Util.field(f, 2), 0);
                c.ts = Util.toLong(Util.field(f, 3), 0);
                c.group = "1".equals(Util.field(f, 4));
                c.last = Util.field(f, 5);
                fresh.addElement(c);
            }
            synchronized (chats) {
                chats.removeAllElements();
                for (int i = 0; i < fresh.size(); i++) chats.addElement(fresh.elementAt(i));
            }
            setStatus("");
        } catch (Exception e) {
            setStatus("Connecting...");
        }
    }

    void refresh() { new Thread(new Runnable() { public void run() { loadChats(); } }).start(); }

    void refreshList() { if (chatList != null) chatList.repaint(); }

    Chat chat(String id, String name) {
        synchronized (chats) {
            for (int i = 0; i < chats.size(); i++) {
                Chat c = (Chat) chats.elementAt(i);
                if (c.id.equals(id)) return c;
            }
            Chat c = new Chat(id, name == null || name.length() == 0 ? id : name);
            c.group = id.endsWith("@g.us");
            chats.insertElementAt(c, 0);
            return c;
        }
    }

    void openChat(Chat c) {
        c.unread = 0;
        MsgPopup.clearChat(this, c);
        if (open != null) open.close();
        open = new ChatScreen(this, c);
        display.setCurrent(open);
        open.load();
    }

    void backToList() {
        updateNotification();
        if (open != null) open.close();
        open = null;
        if (chatList == null) chatList = new ChatList(this);
        display.setCurrent(chatList);
        chatList.repaint();
    }

    String status() { return status; }

    String myName() { return st.get("me", "You"); }

    void setStatus(String s) {
        status = s == null ? "" : s;
        refreshList();
        if (open != null) open.repaint();
    }

    Displayable home() { return open != null ? (Displayable) open : chatList; }

    // ------------------------------------------------------------------ calls log
    private void loadCalls() {
        callStore.load();
        missedCalls = callStore.getInt("missed", 0);
        for (int i = 0; i < MAX_CALLS; i++) {
            String s = callStore.get("c" + i, null);
            if (s == null) break;
            CallEntry c = CallEntry.decode(s);
            if (c != null) calls.addElement(c);
        }
    }

    void saveCalls() {
        callStore.clear();
        callStore.put("missed", missedCalls);
        synchronized (calls) {
            for (int i = 0; i < calls.size() && i < MAX_CALLS; i++) callStore.put("c" + i, ((CallEntry) calls.elementAt(i)).encode());
        }
        callStore.save();
    }

    void logCall(String id, String from, String name, String phone, boolean video, String state) {
        synchronized (calls) {
            CallEntry c = null;
            for (int i = 0; i < calls.size(); i++) { CallEntry e = (CallEntry) calls.elementAt(i); if (e.id.equals(id)) { c = e; break; } }
            if (c == null) {
                c = new CallEntry();
                c.id = id; c.from = from; c.name = name; c.phone = phone; c.video = video; c.state = state;
                c.ts = api.now();
                calls.insertElementAt(c, 0);
                while (calls.size() > MAX_CALLS) calls.removeElementAt(calls.size() - 1);
            }
            if ("missed".equals(state) && !"missed".equals(c.state)) missedCalls++;
            if (!"rejected".equals(c.state) || "accepted".equals(state)) c.state = state;
            if (phone.length() > 0) c.phone = phone;
        }
        saveCalls();
        refreshList();
    }

    // ------------------------------------------------------------------ live events
    synchronized void startPoller() {
        if (polling) return;
        polling = true;
        loopAt = System.currentTimeMillis();
        new Thread(this).start();
        // watchdog: a silently dropped connection can block a read forever on mobile networks; abort it so the loop
        // reconnects, and restart the loop thread if it ever dies
        new Thread(new Runnable() {
            public void run() {
                while (polling) {
                    Util.sleep(5000);
                    long t = System.currentTimeMillis();
                    long started = api.pollStarted;
                    if (started > 0 && t - started > (POLL_WAIT + 25) * 1000L) api.abortPoll();
                    if (t - loopAt > (POLL_WAIT + 150) * 1000L) { loopAt = t; loopGen++; api.abortPoll(); new Thread(WaMidlet.this).start(); }
                }
            }
        }).start();
    }

    /** Register for wake-up SMS (once) and listen while running. */
    private void setupWake(int port) {
        try {
            if (st.getInt("wakePort", 0) != port) {
                if (SmsWake.register(this, port)) st.put("wakePort", port);
            }
            if (smsWake == null) { smsWake = new SmsWake(this, port); smsWake.start(); }
        } catch (Throwable e) { /* no WMA: SMS text fallback still works */ }
    }

    /** A wake SMS arrived while we're running: our connection is probably dead — reconnect right away. */
    void wakeSignal() {
        api.abortPoll();
        loopAt = System.currentTimeMillis();
    }

    public void run() {
        int backoff = 5;
        int saves = 0;
        final int gen = loopGen;
        while (polling && gen == loopGen) {
            loopAt = System.currentTimeMillis();
            try {
                Api.Resp r = api.get("/v1/poll?c=" + cursor + "&w=" + POLL_WAIT);
                if (r.code == 401) {
                    setStatus("Not authorised - re-syncing clock");
                    try { api.syncClock(); } catch (Exception e) { /* ignore */ }
                    Util.sleep(15000);
                    continue;
                }
                String[] ls = r.lines();
                if (ls.length == 0) throw new Exception("empty reply " + r.code);
                String[] h = Util.fields(ls[0]);
                if ("RESET".equals(h[0])) {
                    cursor = Util.toLong(Util.field(h, 1), cursor);
                    loadChats();
                } else if ("OK".equals(h[0])) {
                    for (int i = 1; i < ls.length; i++) {
                        try { onEvent(Util.fields(ls[i])); } catch (Throwable e) { /* skip a bad record */ }
                    }
                    cursor = Util.toLong(Util.field(h, 1), cursor);
                } else throw new Exception(Util.field(h, 1));
                if (status.startsWith("Connecting") || status.startsWith("Not auth")) setStatus("");
                if (++saves % 10 == 0 || ls.length > 1) { st.put("cursor", cursor); st.save(); }
                backoff = 5;
            } catch (Throwable e) {
                setStatus("Connecting...");
                Util.sleep(backoff * 1000L);
                backoff = Math.min(backoff * 2, 30); // keep retrying often: the server SMS-escalates after 8-30 s anyway
            }
        }
    }

    private void onEvent(String[] f) {
        String kind = Util.field(f, 1);
        if ("M".equals(kind)) {
            String chatId = f[2];
            Msg m = new Msg();
            m.id = Util.field(f, 4);
            m.me = "1".equals(Util.field(f, 5));
            m.ts = Util.toLong(Util.field(f, 6), api.now());
            m.type = Util.field(f, 7);
            m.author = Util.field(f, 8);
            m.text = Util.field(f, 9);
            m.status = m.me ? "sent" : "";
            Chat c = chat(chatId, Util.field(f, 3));
            if (Util.field(f, 3).length() > 0 && !c.group) c.name = f[3];
            c.ts = m.ts;
            c.last = (c.group && m.author.length() > 0 ? m.author + ": " : m.me ? "You: " : "") + m.text;
            synchronized (chats) { chats.removeElement(c); chats.insertElementAt(c, 0); }
            boolean viewing = open != null && open.chat == c && open.isShown();
            if (!m.me && !viewing) c.unread++;
            if (open != null && open.chat == c) open.incoming(m);
            if (!m.me && !viewing) MsgPopup.add(this, c, m);
            refreshList();
            if (!m.me) notifyMessage((c.group && m.author.length() > 0 ? m.author + " @ " + c.name : c.name) + ": " + m.text, !viewing);
        } else if ("C".equals(kind)) {
            String callId = f[2], from = Util.field(f, 3), name = Util.field(f, 4), state = Util.field(f, 6), phone = Util.field(f, 7);
            boolean video = "1".equals(Util.field(f, 5));
            logCall(callId, from, name, phone, video, state);
            CallScreen.event(this, callId, from, name, video, state, phone);
        } else if ("K".equals(kind)) {
            if (open != null) open.ack(Util.field(f, 2), Util.field(f, 3));
        } else if ("D".equals(kind)) {
            if (open != null) open.deleted(Util.field(f, 3));
        } else if ("S".equals(kind)) {
            String s = Util.field(f, 2);
            setStatus("ready".equals(s) ? "" : "WhatsApp: " + s);
        }
    }

    boolean foreground() {
        Displayable d = display.getCurrent();
        return d != null && d.isShown();
    }

    /**
     * New-message alert, SMS style. S60 ignores vibrate/backlight for a background MIDlet, so when we're hidden we
     * play the chime (audio still works), update the status-area notification ("3 new messages"), and — unless turned
     * off — bring up the message popup over whatever is on screen, where vibration works again. Inside the app it's a
     * toast instead, unless the popup is already up (then it just gains the message).
     */
    void notifyMessage(String text, boolean loud) {
        long t = System.currentTimeMillis();
        boolean fg = foreground(), popupUp = MsgPopup.showing();
        final String line = Util.clip(text.replace('\n', ' '), 70);
        updateNotification();
        Displayable cur = display.getCurrent();
        if (t - lastNotify < 4000) {
            if (fg && !popupUp && cur instanceof Screen && loud) ((Screen) cur).toast(line);
            return;
        }
        lastNotify = t;
        if (!loud) { tone(84, 80); return; }
        if (st.getBool("snd", true)) Sound.chime();
        if (!fg && st.getBool("popup", true)) {
            if (MsgPopup.count() > 0) MsgPopup.popUp(this); else bringToFront();
        } else if (fg && !popupUp && UI.KEYPAD && st.getBool("popup", true) && MsgPopup.count() > 0
                && cur instanceof Screen && !((Screen) cur).busy()) {
            MsgPopup.popUp(this); // keyboard phones: the SMS-style popup inside the app too (Fire opens the chat)
        } else if (fg && !popupUp && cur instanceof Screen) {
            ((Screen) cur).toast(line + (UI.KEYPAD && MsgPopup.count() > 0 ? "  (Options > New messages)" : ""));
        }
        buzz(fg ? 0 : 600);
        MsgPopup.scheduleReminder(this, true);
    }

    /** Reminder while messages stay unread (Settings): chime again and bring the popup back. */
    void remind() {
        if (MsgPopup.count() == 0) return;
        if (st.getBool("snd", true)) Sound.chime();
        boolean fg = foreground();
        if (!MsgPopup.showing() && st.getBool("popup", true)) MsgPopup.popUp(this);
        buzz(fg ? 0 : 600);
    }

    /** Status-area notification mirrors the unread popup queue: "Name: text", "3 new messages", or nothing. */
    void updateNotification() {
        if (notifier == null) return;
        String s = MsgPopup.summary();
        if (s == null) notifier.clear(); else notifier.show("WhatsApp", s);
    }

    /** Vibrate + flash, optionally after a delay (gives a just-surfaced app time to reach the foreground). */
    void buzz(final long delay) {
        if (delay <= 0) {
            if (st.getBool("vib", true)) display.vibrate(700);
            display.flashBacklight(2000);
            return;
        }
        new Thread(new Runnable() {
            public void run() {
                Util.sleep(delay);
                if (st.getBool("vib", true)) display.vibrate(700);
                display.flashBacklight(2000);
            }
        }).start();
    }

    void bringToFront() {
        display.setCurrent(home());
        try { resumeRequest(); } catch (Throwable e) { /* ignore */ }
    }


    static void tone(int note, int ms) {
        try { Manager.playTone(note, ms, 90); } catch (Throwable e) { /* no tone support */ }
    }

    // ------------------------------------------------------------------ settings / new chat
    void showSettings() {
        settingsForm = new Form("Settings");
        gAlerts = new ChoiceGroup("New message alert", ChoiceGroup.MULTIPLE,
                new String[] { "Vibrate", "Sound", "Message popup with quick reply (like SMS)" }, null);
        gAlerts.setSelectedIndex(0, st.getBool("vib", true));
        gAlerts.setSelectedIndex(1, st.getBool("snd", true));
        gAlerts.setSelectedIndex(2, st.getBool("popup", true));
        gBg = new ChoiceGroup("Check when app is closed", ChoiceGroup.EXCLUSIVE,
                new String[] { "Off", "Every 15 min", "Every 30 min", "Every 60 min" }, null);
        int bg = st.getInt("bg", 0);
        gBg.setSelectedIndex(bg == 15 ? 1 : bg == 30 ? 2 : bg == 60 ? 3 : 0, true);
        gRemind = new ChoiceGroup("Remind about unread messages (3 times)", ChoiceGroup.EXCLUSIVE,
                new String[] { "Off", "Every 2 min", "Every 5 min", "Every 15 min" }, null);
        int rm = st.getInt("remind", 0);
        gRemind.setSelectedIndex(rm == 2 ? 1 : rm == 5 ? 2 : rm == 15 ? 3 : 0, true);
        gSave = new ChoiceGroup("Save photos & videos to", ChoiceGroup.EXCLUSIVE,
                new String[] { "Memory card (E:)", "Phone memory (C:)", "Ask every time" }, null);
        gSave.setSelectedIndex(Saver.pref(this), true);
        gLayout = new ChoiceGroup("Screen layout", ChoiceGroup.EXCLUSIVE, new String[] {
                "Automatic (this phone: " + (UI.detectedKeys ? "keyboard" : "touch") + ")",
                "Keyboard + Navi key (E72, E71, E63)", "Touch screen (5800, N97)" }, null);
        gLayout.setSelectedIndex(Math.max(0, Math.min(2, st.getInt("layout", UI.AUTO))), true);
        fServer = new TextField("Server", api.base, 120, TextField.URL);
        settingsForm.append(gAlerts);
        settingsForm.append(gRemind);
        settingsForm.append(gBg);
        settingsForm.append(gSave);
        settingsForm.append(gLayout);
        settingsForm.append(fServer);
        settingsForm.append(new StringItem("Tip", "Keep WhatsApp running in the background (red key, Back, or menu > Run in background) so messages and calls ring. Exit from the menu stops notifications."));
        settingsForm.append(new StringItem("Device", st.get("dev", "-") + "  " + myName()));
        settingsForm.addCommand(cSave);
        settingsForm.addCommand(cBack);
        settingsForm.addCommand(cUnpair);
        settingsForm.setCommandListener(this);
        display.setCurrent(settingsForm);
    }

    private void saveSettings() {
        st.putBool("vib", gAlerts.isSelected(0));
        st.putBool("snd", gAlerts.isSelected(1));
        st.putBool("popup", gAlerts.isSelected(2));
        int i = gBg.getSelectedIndex();
        st.put("bg", i == 1 ? 15 : i == 2 ? 30 : i == 3 ? 60 : 0);
        st.put("saveTo", gSave.getSelectedIndex());
        int lay = gLayout.getSelectedIndex();
        st.put("layout", lay);
        UI.setKeypad(lay == UI.FORCE_KEYS || (lay == UI.AUTO && UI.detectedKeys));
        if (UI.KEYPAD) chatList.keysOn();
        int ri = gRemind.getSelectedIndex();
        st.put("remind", ri == 1 ? 2 : ri == 2 ? 5 : ri == 3 ? 15 : 0);
        if (st.getInt("remind", 0) == 0) MsgPopup.cancelReminder();
        api.setBase(fServer.getString());
        st.put("server", api.base);
        st.save();
        display.setCurrent(chatList);
    }

    /** WhatsApp-style contact picker. */
    void newChat() {
        if (contactsScreen == null) contactsScreen = new ContactsScreen(this);
        contactsScreen.show();
    }

    void loadContacts() {
        contactsLoading = true;
        try {
            Api.Resp r = api.get("/v1/contacts");
            if (!r.ok()) { info("Contacts: " + r.error()); return; }
            String[] ls = r.lines();
            Vector fresh = new Vector();
            for (int i = 1; i < ls.length; i++) {
                String[] f = Util.fields(ls[i]);
                if (f.length >= 2) fresh.addElement(new Contact(f[0], f[1], Util.field(f, 2)));
            }
            synchronized (contacts) {
                contacts.removeAllElements();
                for (int i = 0; i < fresh.size(); i++) contacts.addElement(fresh.elementAt(i));
            }
        } catch (Exception e) {
            info("Contacts: offline");
        } finally {
            contactsLoading = false;
        }
    }

    void newChatByNumber() {
        newChatBox = new TextBox("Number with country code", "91", 20, TextField.PHONENUMBER);
        newChatBox.addCommand(cGo);
        newChatBox.addCommand(cBack);
        newChatBox.setCommandListener(this);
        display.setCurrent(newChatBox);
    }

    private void startNewChat(final String num) {
        display.setCurrent(chatList);
        chatList.toast("Checking " + num + "...");
        new Thread(new Runnable() {
            public void run() {
                try {
                    Api.Resp r = api.get("/v1/check?num=" + Util.url(num));
                    if (!r.ok()) { chatList.toast(r.error()); return; }
                    openChat(chat(Util.field(r.head(), 1), "+" + num));
                } catch (Exception e) { chatList.toast("Offline: " + e.getMessage()); }
            }
        }).start();
    }

    // ------------------------------------------------------------------ helpers
    void alert(String title, String text, Displayable next) {
        Alert a = new Alert(title, text, null, AlertType.ERROR);
        a.setTimeout(Alert.FOREVER);
        display.setCurrent(a, next == null ? display.getCurrent() : next);
    }

    void info(String text) {
        Displayable cur = display.getCurrent();
        if (cur instanceof Screen) ((Screen) cur).toast(text);
        else {
            Alert a = new Alert("WhatsApp", text, null, AlertType.INFO);
            a.setTimeout(2500);
            display.setCurrent(a, home());
        }
    }

    boolean dial(String phone) {
        try { platformRequest("tel:+" + phone); return true; } catch (Exception e) { return false; }
    }

    boolean openUrl(String url) {
        try { platformRequest(url); return true; } catch (Exception e) { return false; }
    }

    String rid() { return st.get("dev", "x") + Long.toString(System.currentTimeMillis(), 36); }

    public void commandAction(Command c, Displayable d) {
        if (c == cExit) exit();
        else if (c == cPair) pair();
        else if (c == cSave) saveSettings();
        else if (c == cGo) startNewChat(newChatBox.getString().trim());
        else if (c == cUnpair) {
            polling = false;
            st.put("secret", null); st.put("dev", null); st.put("cursor", -1); st.save();
            api.secret = null;
            showSetup();
        } else if (c == cBack) display.setCurrent(chatList);
    }
}
