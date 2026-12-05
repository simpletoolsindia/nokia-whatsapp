package wa;

import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Form;
import javax.microedition.lcdui.Image;
import javax.microedition.lcdui.ImageItem;
import javax.microedition.lcdui.Item;
import javax.microedition.lcdui.StringItem;

/** Full-width photo with its caption; the save commands store the full-size original on the memory card or in phone memory. */
final class Viewer extends Form implements CommandListener, Saver.Listener {
    private final WaMidlet m;
    private final Displayable back;
    private final String chatId;
    private final Msg msg;
    private final Command cBack = new Command("Back", Command.BACK, 1);
    private final Command cCard, cPhone;

    Viewer(WaMidlet m, Displayable back, Image img, String caption, String chatId, Msg msg) {
        super("Photo");
        this.m = m;
        this.back = back;
        this.chatId = chatId;
        this.msg = msg;
        // the default place from Settings comes first in Options
        boolean phoneFirst = Saver.pref(m) == Saver.PHONE;
        cCard = new Command(ChatScreen.SAVE_CARD, Command.SCREEN, phoneFirst ? 2 : 1);
        cPhone = new Command(ChatScreen.SAVE_PHONE, Command.SCREEN, phoneFirst ? 1 : 2);
        append(new ImageItem(null, img, Item.LAYOUT_CENTER, "photo"));
        if (caption != null && caption.length() > 0 && !caption.startsWith("[")) append(new StringItem(null, caption));
        if (msg != null && Saver.canSave(msg)) {
            if (Saver.isSaved(msg)) setTitle("Photo (saved)");
            addCommand(cCard);
            addCommand(cPhone);
        }
        addCommand(cBack);
        setCommandListener(this);
    }

    void show() { m.display.setCurrent(this); }

    public void commandAction(Command c, Displayable d) {
        if (c == cCard) Saver.save(m, chatId, msg, this, Saver.CARD);
        else if (c == cPhone) Saver.save(m, chatId, msg, this, Saver.PHONE);
        else m.display.setCurrent(back);
    }

    public void saveUpdate(String text, boolean important) {
        if (text.length() > 0) setTitle(text);
        else if (Saver.isSaved(msg)) setTitle("Photo (saved)");
    }

    /** Nearest-neighbour downscale to fit maxW×maxH, one source row at a time to keep the heap small. */
    static Image fit(Image src, int maxW, int maxH) {
        int sw = src.getWidth(), sh = src.getHeight();
        if (sw <= maxW && sh <= maxH) return src;
        int dw = maxW, dh = sh * maxW / sw;
        if (dh > maxH) { dh = maxH; dw = sw * maxH / sh; }
        int[] row = new int[sw];
        int[] out = new int[dw * dh];
        for (int y = 0; y < dh; y++) {
            src.getRGB(row, 0, sw, 0, y * sh / dh, sw, 1);
            for (int x = 0; x < dw; x++) out[y * dw + x] = row[x * sw / dw];
        }
        return Image.createRGBImage(out, dw, dh, false);
    }
}
