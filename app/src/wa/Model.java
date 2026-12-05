package wa;

/** A chat in the list. */
final class Chat {
    String id, name, last = "";
    int unread;
    long ts;
    boolean group;

    Chat(String id, String name) { this.id = id; this.name = name; }

    String phone() {
        int at = id.indexOf('@');
        String n = at > 0 ? id.substring(0, at) : id;
        if (group || !id.endsWith("@c.us") || n.length() < 6) return "";
        for (int i = 0; i < n.length(); i++) if (n.charAt(i) < '0' || n.charAt(i) > '9') return "";
        return n;
    }
}

/** A message shown in a chat. */
final class Msg {
    String id, type, author, text, status;
    boolean me;
    long ts;
    boolean pending;       // sent from this phone, waiting for the server's id

    // layout cache (ChatScreen)
    java.util.Vector lines;
    int layoutW, bw, bh, y, chipY; // layoutW: key of the last measure (width + flags), 0 = measure again
    boolean dateChip, firstOfRun, metaInline;
    long durMs;

    boolean isImage() { return "image".equals(type) || "sticker".equals(type); }
    boolean isAudio() { return "audio".equals(type) || "voice".equals(type) || "ptt".equals(type); }
    boolean isVideo() { return "video".equals(type); }
    boolean isDoc() { return "document".equals(type); }
    boolean hasMedia() { return isImage() || isAudio() || isVideo() || isDoc(); }

    String body() {
        String t = text == null ? "" : text;
        if (!hasMedia()) return t;
        // live events arrive as "[Photo] caption"; history rows carry just the caption
        if (t.startsWith("[")) {
            int i = t.indexOf("] ");
            t = i > 0 ? t.substring(i + 2) : (t.endsWith("]") ? "" : t);
        }
        return t.length() > 0 ? label() + "\n" + t : label();
    }

    /** Text without the "[Photo]"-style prefix that live events carry. */
    String caption() {
        String t = text == null ? "" : text;
        if (hasMedia() && t.startsWith("[")) {
            int i = t.indexOf("] ");
            t = i > 0 ? t.substring(i + 2) : (t.endsWith("]") ? "" : t);
        }
        return t;
    }

    String label() {
        if (isImage()) return "sticker".equals(type) ? "[Sticker - open]" : "[Photo - open]";
        if (isAudio()) return "[Voice note - play]";
        if (isVideo()) return "[Video - play]";
        if (isDoc()) return "[Document - open]";
        return "";
    }
}

/** A WhatsApp call shown in the CALLS tab. */
final class CallEntry {
    String id, from, name, phone, state;
    boolean video;
    long ts;

    boolean missed() { return "missed".equals(state) || "ring".equals(state); }

    String encode() {
        return Util.esc(id) + "\t" + Util.esc(from) + "\t" + Util.esc(name) + "\t" + Util.esc(phone) + "\t" + state + "\t" + (video ? 1 : 0) + "\t" + ts;
    }

    static CallEntry decode(String s) {
        String[] f = Util.fields(s);
        if (f.length < 7) return null;
        CallEntry c = new CallEntry();
        c.id = f[0]; c.from = f[1]; c.name = f[2]; c.phone = f[3]; c.state = f[4];
        c.video = "1".equals(f[5]);
        c.ts = Util.toLong(f[6], 0);
        return c;
    }
}

/** An address-book contact (from the bridge's /v1/contacts). */
final class Contact {
    String id, name, phone, lower;
    Contact(String id, String name, String phone) { this.id = id; this.name = name; this.phone = phone; this.lower = name.toLowerCase(); }
}
