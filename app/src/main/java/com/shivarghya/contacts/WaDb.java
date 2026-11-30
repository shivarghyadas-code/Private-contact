package com.shivarghya.contacts;

import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * WhatsApp messages saved on the phone (from WhatsApp's notifications, see WaListener).
 * Android does not let any app read WhatsApp's own chat history, so only messages that
 * arrive while notification access is on are here. Nothing ever leaves the phone.
 */
final class WaDb extends SQLiteOpenHelper {

    static final class Msg {
        String chat, sender, text, pkg;
        long time;
        boolean group;
    }

    static final class Chat {
        String chat, last;
        long time;
        int count;
        boolean group;
    }

    private static WaDb instance;

    static synchronized WaDb get(Context c) {
        if (instance == null) instance = new WaDb(c.getApplicationContext());
        return instance;
    }

    private WaDb(Context c) {
        super(c, "whatsapp.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE msg (_id INTEGER PRIMARY KEY, pkg TEXT, chat TEXT NOT NULL, chat_key TEXT,"
                + " sender TEXT, text TEXT NOT NULL, time INTEGER NOT NULL, grp INTEGER NOT NULL DEFAULT 0,"
                + " UNIQUE(chat, sender, time, text) ON CONFLICT IGNORE)");
        db.execSQL("CREATE INDEX msg_chat ON msg(chat, time)");
        db.execSQL("CREATE INDEX msg_key ON msg(chat_key)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
    }

    /** "+91 98123 45678" → "9812345678"; names → "" */
    static String keyOf(String chat) {
        if (chat == null || Num.hasLetter(chat)) return "";
        String d = Num.digits(chat);
        return d.length() >= 10 ? Num.key(chat) : "";
    }

    /**
     * Messages with WhatsApp's own time stamp are unique by (chat, sender, time, text).
     * "fuzzy" = old-style notifications that only have the time they were shown: WhatsApp
     * re-shows them, so the same text in the same chat within 15 minutes is skipped.
     */
    void add(Msg m, boolean fuzzy) {
        if (m.chat == null || m.text == null || m.text.trim().isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        if (fuzzy) {
            try (Cursor cur = db.rawQuery("SELECT 1 FROM msg WHERE chat=? AND text=? AND ABS(time-?)<900000 LIMIT 1",
                    new String[]{m.chat, m.text, String.valueOf(m.time)})) {
                if (cur.moveToFirst()) return;
            }
        }
        ContentValues v = new ContentValues();
        v.put("pkg", m.pkg);
        v.put("chat", m.chat);
        v.put("chat_key", keyOf(m.chat));
        v.put("sender", m.sender);
        v.put("text", m.text);
        v.put("time", m.time);
        v.put("grp", m.group ? 1 : 0);
        db.insert("msg", null, v);
    }

    /** Keep the last 2 years. */
    void trim() {
        long cut = System.currentTimeMillis() - 730L * 86_400_000L;
        getWritableDatabase().delete("msg", "time<?", new String[]{String.valueOf(cut)});
    }

    List<Chat> chats() {
        List<Chat> out = new ArrayList<>();
        try (Cursor cur = getReadableDatabase().rawQuery(
                "SELECT chat, MAX(time) t, COUNT(*), MAX(grp), (SELECT text FROM msg m2 WHERE m2.chat=msg.chat ORDER BY time DESC LIMIT 1)"
                        + " FROM msg GROUP BY chat ORDER BY t DESC LIMIT 500", null)) {
            while (cur.moveToNext()) {
                Chat ch = new Chat();
                ch.chat = cur.getString(0);
                ch.time = cur.getLong(1);
                ch.count = cur.getInt(2);
                ch.group = cur.getInt(3) != 0;
                ch.last = cur.getString(4);
                out.add(ch);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    List<Msg> messages(String chat, int limit) {
        return query("chat=?", new String[]{chat}, limit);
    }

    /** Messages from a contact: their own chat (by name or number), and what they wrote in groups. */
    List<Msg> forContact(String name, Set<String> keys, int limit) {
        StringBuilder w = new StringBuilder("(grp=0 AND chat=?) OR (grp=1 AND sender=?)");
        List<String> args = new ArrayList<>();
        args.add(name);
        args.add(name);
        for (String k : keys) {
            if (k.length() < 10) continue;
            w.append(" OR chat_key=?");
            args.add(k);
        }
        return query(w.toString(), args.toArray(new String[0]), limit);
    }

    private List<Msg> query(String where, String[] args, int limit) {
        List<Msg> out = new ArrayList<>();
        try (Cursor cur = getReadableDatabase().query("msg", new String[]{"chat", "sender", "text", "time", "grp", "pkg"},
                where, args, null, null, "time DESC", String.valueOf(limit))) {
            while (cur.moveToNext()) {
                Msg m = new Msg();
                m.chat = cur.getString(0);
                m.sender = cur.getString(1);
                m.text = cur.getString(2);
                m.time = cur.getLong(3);
                m.group = cur.getInt(4) != 0;
                m.pkg = cur.getString(5);
                out.add(m);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    int count() {
        try (Cursor cur = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM msg", null)) {
            return cur.moveToFirst() ? cur.getInt(0) : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    void clear() {
        getWritableDatabase().delete("msg", null, null);
    }

    /** Is "Notification access" switched on for Private Contacts? */
    static boolean listening(Context c) {
        String on = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        if (on == null) return false;
        String me = new ComponentName(c, WaListener.class).flattenToString();
        String meShort = new ComponentName(c, WaListener.class).flattenToShortString();
        for (String s : on.split(":")) if (s.equals(me) || s.equals(meShort)) return true;
        return false;
    }
}
