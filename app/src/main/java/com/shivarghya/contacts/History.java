package com.shivarghya.contacts;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CallLog;
import android.provider.ContactsContract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Call history and SMS from the phone (read only — Private Dialer and Private Messages keep them). */
final class History {
    private History() {}

    static final class Call {
        String number, name;
        long date, duration, contactId = -1;
        int type, times = 1;
    }

    static final class Sms {
        String number, body;
        long date;
        boolean sent;
    }

    static boolean canReadCalls(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canReadSms(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    private static final String[] PROJ = {CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE,
            CallLog.Calls.DURATION};

    /** All recent calls, repeated calls from one number in a row grouped together. */
    static List<Call> recent(Context c, int limit, boolean missedOnly) {
        List<Call> out = new ArrayList<>();
        if (!canReadCalls(c)) return out;
        String where = missedOnly ? CallLog.Calls.TYPE + "=" + CallLog.Calls.MISSED_TYPE : null;
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI, PROJ, where, null,
                CallLog.Calls.DEFAULT_SORT_ORDER)) {
            Call prev = null;
            int scanned = 0;
            while (cur != null && cur.moveToNext() && out.size() < limit && scanned < 4000) {
                scanned++;
                Call r = row(cur);
                if (prev != null && prev.type == r.type && Num.same(prev.number, r.number)
                        && prev.date - r.date < 6 * 3600_000L) {
                    prev.times++;
                    continue;
                }
                out.add(r);
                prev = r;
            }
        } catch (RuntimeException ignored) {
        }
        for (Call r : out) name(c, r);
        return out;
    }

    /** Every call with one contact (any of their numbers), newest first. */
    static List<Call> forNumbers(Context c, Set<String> keys, int limit) {
        List<Call> out = new ArrayList<>();
        if (!canReadCalls(c) || keys.isEmpty()) return out;
        StringBuilder where = new StringBuilder();
        List<String> args = new ArrayList<>();
        for (String k : keys) {
            if (k.isEmpty()) continue;
            if (where.length() > 0) where.append(" OR ");
            where.append(CallLog.Calls.NUMBER).append(" LIKE ?");
            args.add("%" + k);
        }
        if (args.isEmpty()) return out;
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI, PROJ, where.toString(),
                args.toArray(new String[0]), CallLog.Calls.DEFAULT_SORT_ORDER)) {
            while (cur != null && cur.moveToNext() && out.size() < limit) {
                Call r = row(cur);
                if (keys.contains(Num.key(r.number))) out.add(r);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    /** Numbers called most often (for "Most called" in Favourites). */
    static List<Call> mostCalled(Context c, int howMany) {
        Map<String, Call> count = new LinkedHashMap<>();
        if (!canReadCalls(c)) return new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI, PROJ, null, null,
                CallLog.Calls.DEFAULT_SORT_ORDER)) {
            int scanned = 0;
            while (cur != null && cur.moveToNext() && scanned++ < 600) {
                Call r = row(cur);
                if (!Num.isPersonal(r.number) || r.type == CallLog.Calls.BLOCKED_TYPE) continue;
                Call have = count.get(Num.key(r.number));
                if (have == null) count.put(Num.key(r.number), r);
                else have.times++;
            }
        } catch (RuntimeException ignored) {
        }
        List<Call> all = new ArrayList<>(count.values());
        all.sort((a, b) -> Integer.compare(b.times, a.times));
        List<Call> out = new ArrayList<>();
        for (Call r : all) {
            if (out.size() >= howMany || r.times < 2) break;
            name(c, r);
            if (r.contactId >= 0) out.add(r);
        }
        return out;
    }

    private static Call row(Cursor cur) {
        Call r = new Call();
        r.number = cur.getString(0);
        if (r.number == null) r.number = "";
        r.date = cur.getLong(1);
        r.type = cur.getInt(2);
        r.duration = cur.getLong(3);
        return r;
    }

    // number → "id|name" ("" = not saved)
    private static final Map<String, String> NAMES = new ConcurrentHashMap<>();

    static void clearNames() {
        NAMES.clear();
    }

    private static void name(Context c, Call r) {
        if (r.number.isEmpty() || Num.hasLetter(r.number) || !Store.canRead(c)) return;
        String k = Num.key(r.number);
        String hit = NAMES.get(k);
        if (hit == null) {
            hit = "";
            Uri u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(r.number.trim()));
            try (Cursor cur = c.getContentResolver().query(u, new String[]{ContactsContract.PhoneLookup._ID,
                    ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
                if (cur != null && cur.moveToFirst()) hit = cur.getLong(0) + "|" + cur.getString(1);
            } catch (RuntimeException ignored) {
            }
            NAMES.put(k, hit);
        }
        int bar = hit.indexOf('|');
        if (bar > 0) {
            r.contactId = Long.parseLong(hit.substring(0, bar));
            r.name = hit.substring(bar + 1);
        }
    }

    static String label(int type) {
        switch (type) {
            case CallLog.Calls.INCOMING_TYPE: return "↙ Incoming";
            case CallLog.Calls.OUTGOING_TYPE: return "↗ Outgoing";
            case CallLog.Calls.MISSED_TYPE: return "✕ Missed";
            case CallLog.Calls.REJECTED_TYPE: return "⊘ Declined";
            case CallLog.Calls.BLOCKED_TYPE: return "⛔ Blocked";
            case CallLog.Calls.VOICEMAIL_TYPE: return "Voicemail";
            default: return "Call";
        }
    }

    static int color(int type) {
        switch (type) {
            case CallLog.Calls.INCOMING_TYPE: return Ui.GREEN;
            case CallLog.Calls.OUTGOING_TYPE: return Ui.BLUE;
            case CallLog.Calls.MISSED_TYPE: return Ui.RED;
            default: return Ui.GREY;
        }
    }

    /** SMS with one contact (any of their numbers), newest first. */
    static List<Sms> sms(Context c, Set<String> keys, int limit) {
        List<Sms> out = new ArrayList<>();
        if (!canReadSms(c) || keys.isEmpty()) return out;
        StringBuilder where = new StringBuilder();
        List<String> args = new ArrayList<>();
        for (String k : keys) {
            if (k.length() < 6) continue;
            if (where.length() > 0) where.append(" OR ");
            where.append("address LIKE ?");
            args.add("%" + k);
        }
        if (args.isEmpty()) return out;
        try (Cursor cur = c.getContentResolver().query(Uri.parse("content://sms"),
                new String[]{"address", "body", "date", "type"}, "(" + where + ")",
                args.toArray(new String[0]), "date DESC")) {
            while (cur != null && cur.moveToNext() && out.size() < limit) {
                Sms s = new Sms();
                s.number = cur.getString(0);
                s.body = cur.getString(1);
                s.date = cur.getLong(2);
                int type = cur.getInt(3);
                s.sent = type == 2 || type == 4 || type == 5 || type == 6;
                if (s.body == null || !keys.contains(Num.key(s.number))) continue;
                out.add(s);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }
}
