package com.shivarghya.contacts;

import android.app.Notification;
import android.app.Person;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Saves incoming WhatsApp messages from WhatsApp's notifications, so each contact's page
 * can show what they wrote. Reads only WhatsApp / WhatsApp Business notifications; everything
 * stays on the phone (the app has no internet permission).
 */
public class WaListener extends NotificationListenerService {

    private static final String WA = "com.whatsapp", WA_BIZ = "com.whatsapp.w4b";
    private int posted;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            String pkg = sbn.getPackageName();
            if (!WA.equals(pkg) && !WA_BIZ.equals(pkg)) return;
            Notification n = sbn.getNotification();
            if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            save(pkg, n, sbn.getPostTime());
            if (++posted % 200 == 0) WaDb.get(this).trim();
        } catch (RuntimeException ignored) {
            // never crash because of an odd notification
        }
    }

    private void save(String pkg, Notification n, long postTime) {
        Bundle ex = n.extras;
        if (ex == null) return;
        WaDb db = WaDb.get(this);
        CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence convTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
        boolean group = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false);
        Parcelable[] msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES);

        if (msgs != null && msgs.length > 0) {
            String chat = group && convTitle != null ? clean(convTitle.toString()) : null;
            for (Parcelable p : msgs) {
                if (!(p instanceof Bundle)) continue;
                Bundle b = (Bundle) p;
                CharSequence text = b.getCharSequence("text");
                long time = b.getLong("time", postTime);
                String sender = null;
                Person person = b.getParcelable("sender_person");
                if (person != null && person.getName() != null) sender = person.getName().toString();
                if (sender == null && b.getCharSequence("sender") != null) sender = b.getCharSequence("sender").toString();
                if (text == null) continue;
                WaDb.Msg m = new WaDb.Msg();
                m.pkg = pkg;
                m.group = group;
                m.time = time;
                m.text = text.toString();
                m.sender = sender == null ? "You" : sender;               // no sender = Baba's own reply
                m.chat = chat != null ? chat
                        : sender != null ? sender
                        : title != null ? title.toString() : null;
                if (!group && sender == null && title != null) m.chat = clean(title.toString());
                db.add(m, false);
            }
            return;
        }

        // Older-style notification (missed WhatsApp call, single message)
        CharSequence text = ex.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null || text == null) return;
        String t = text.toString();
        String low = t.toLowerCase(java.util.Locale.ROOT);
        String cat = n.category;
        boolean call = Notification.CATEGORY_CALL.equals(cat) || "missed_call".equals(cat)
                || (low.contains("missed") && low.contains("call"));
        if (!call && !Notification.CATEGORY_MESSAGE.equals(cat)) return;
        if (call && !low.contains("missed")) return;                       // ringing / ongoing call: not saved
        if (low.matches("\\d+ new messages?.*")) return;
        String who = clean(title.toString());
        if (who.equalsIgnoreCase("WhatsApp") || who.equalsIgnoreCase("WhatsApp Business")) return;
        WaDb.Msg m = new WaDb.Msg();
        m.pkg = pkg;
        m.chat = who;
        m.sender = who;
        m.text = call ? "📞 " + t : t;
        m.time = postTime;
        db.add(m, true);
    }

    /** "Family (3 messages)" → "Family" */
    static String clean(String s) {
        return s.replaceAll("\\s*\\(\\d+ (new )?messages?\\)$", "").trim();
    }
}
