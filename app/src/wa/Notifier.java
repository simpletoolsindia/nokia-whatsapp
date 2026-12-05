package wa;

/** System-level notification, when the phone's Java runtime has one (see SoftNote). */
interface Notifier {
    void init(WaMidlet m);
    void show(String title, String text);
    void clear();
}
