package com.shivarghya.contacts;

import android.Manifest;
import android.accounts.Account;
import android.content.ContentProviderOperation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.provider.ContactsContract.AggregationExceptions;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.CommonDataKinds.GroupMembership;
import android.provider.ContactsContract.CommonDataKinds.Nickname;
import android.provider.ContactsContract.CommonDataKinds.Note;
import android.provider.ContactsContract.CommonDataKinds.Organization;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.Relation;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.provider.ContactsContract.CommonDataKinds.Website;
import android.provider.ContactsContract.Contacts;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Groups;
import android.provider.ContactsContract.RawContacts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Everything about the phone's contacts: the list, one contact's details, favourite, delete, move to Gmail, join duplicates. */
final class Store {
    private Store() {}

    static boolean canRead(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canWrite(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Standard kinds of contact information (copied when a contact is moved to Gmail). */
    static final Set<String> STANDARD = new HashSet<>(Arrays.asList(
            StructuredName.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE,
            StructuredPostal.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE, Event.CONTENT_ITEM_TYPE,
            Note.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE,
            Relation.CONTENT_ITEM_TYPE, Photo.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.SipAddress.CONTENT_ITEM_TYPE));

    // ------------------------------------------------------------------ list

    static final class Item {
        long id;
        String lookup, name, number = "";
        /** lower-case name + all number digits, for search */
        String search = "";
        final Set<String> keys = new HashSet<>();
        boolean starred, inGmail, hasPhoneCopy, hasPhoto;
        int numbers;

        Uri uri() {
            return Contacts.getLookupUri(id, lookup);
        }
    }

    static List<Item> list(Context c, boolean onlyWithNumbers) {
        List<Item> out = new ArrayList<>();
        if (!canRead(c)) return out;
        ContentResolver cr = c.getContentResolver();
        Map<Long, Item> byId = new LinkedHashMap<>();
        try (Cursor cur = cr.query(Contacts.CONTENT_URI, new String[]{Contacts._ID, Contacts.LOOKUP_KEY,
                        Contacts.DISPLAY_NAME_PRIMARY, Contacts.STARRED, Contacts.HAS_PHONE_NUMBER,
                        Contacts.PHOTO_THUMBNAIL_URI},
                null, null, Contacts.DISPLAY_NAME_PRIMARY + " COLLATE NOCASE ASC")) {
            while (cur != null && cur.moveToNext()) {
                if (onlyWithNumbers && cur.getInt(4) == 0) continue;
                Item it = new Item();
                it.id = cur.getLong(0);
                it.lookup = cur.getString(1);
                it.name = cur.getString(2);
                it.starred = cur.getInt(3) != 0;
                it.hasPhoto = cur.getString(5) != null;
                byId.put(it.id, it);
            }
        } catch (RuntimeException ignored) {
        }
        // numbers
        try (Cursor cur = cr.query(Phone.CONTENT_URI, new String[]{Phone.CONTACT_ID, Phone.NUMBER,
                Phone.IS_SUPER_PRIMARY}, null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                Item it = byId.get(cur.getLong(0));
                String n = cur.getString(1);
                if (it == null || n == null || n.trim().isEmpty()) continue;
                if (!it.keys.add(Num.key(n))) continue;
                it.numbers++;
                if (it.number.isEmpty() || cur.getInt(2) != 0) it.number = n;
            }
        } catch (RuntimeException ignored) {
        }
        // which accounts hold each contact
        try (Cursor cur = cr.query(RawContacts.CONTENT_URI, new String[]{RawContacts.CONTACT_ID,
                RawContacts.ACCOUNT_TYPE}, RawContacts.DELETED + "=0", null, null)) {
            while (cur != null && cur.moveToNext()) {
                Item it = byId.get(cur.getLong(0));
                if (it == null) continue;
                String type = cur.getString(1);
                if (Accounts.isGoogle(type)) it.inGmail = true;
                else if (!Accounts.readOnly(c, type)) it.hasPhoneCopy = true;
            }
        } catch (RuntimeException ignored) {
        }
        for (Item it : byId.values()) {
            if (it.name == null || it.name.trim().isEmpty()) {
                it.name = it.number.isEmpty() ? "(No name)" : Num.pretty(it.number);
            }
            StringBuilder s = new StringBuilder(it.name.toLowerCase(Locale.ROOT));
            for (String k : it.keys) s.append(' ').append(k);
            it.search = s.toString();
            out.add(it);
        }
        return out;
    }

    static boolean matches(Item it, String q) {
        if (q == null || q.isEmpty()) return true;
        String low = q.toLowerCase(Locale.ROOT).trim();
        if (it.search.contains(low)) return true;
        String d = Num.digits(q);
        if (d.length() >= 3) {
            for (String k : it.keys) if (k.contains(d) || (d.length() > 10 && d.endsWith(k))) return true;
        }
        // first letters: "rk" finds "Ram Kumar"
        if (low.length() >= 2 && !low.contains(" ")) {
            StringBuilder ini = new StringBuilder();
            for (String w : it.name.toLowerCase(Locale.ROOT).split("\\s+")) if (!w.isEmpty()) ini.append(w.charAt(0));
            return ini.toString().startsWith(low);
        }
        return false;
    }

    // ------------------------------------------------------------------ one contact

    static final class Field {
        long dataId, rawId;
        String mime, value, label = "";
        int type;
        String customLabel;
        boolean primary;
    }

    static final class Raw {
        long id;
        String type, account;
        boolean readOnly;
    }

    static final class Detail {
        long id;
        String lookup, name;
        boolean starred;
        final List<Field> phones = new ArrayList<>(), emails = new ArrayList<>(), addresses = new ArrayList<>(),
                events = new ArrayList<>(), websites = new ArrayList<>(), wa = new ArrayList<>(),
                nicknames = new ArrayList<>(), relations = new ArrayList<>();
        String company, title, note;
        final List<Raw> raws = new ArrayList<>();
        final List<String> groups = new ArrayList<>();

        Uri uri() {
            return Contacts.getLookupUri(id, lookup);
        }

        boolean inGmail() {
            for (Raw r : raws) if (Accounts.isGoogle(r.type)) return true;
            return false;
        }

        String gmailAccount() {
            for (Raw r : raws) if (Accounts.isGoogle(r.type)) return r.account;
            return null;
        }

        /** Raw contact that Edit changes: the Gmail copy first, otherwise any editable copy. */
        Raw editable() {
            for (Raw r : raws) if (Accounts.isGoogle(r.type)) return r;
            for (Raw r : raws) if (!r.readOnly) return r;
            return raws.isEmpty() ? null : raws.get(0);
        }

        Set<String> numberKeys() {
            Set<String> s = new HashSet<>();
            for (Field f : phones) s.add(Num.key(f.value));
            return s;
        }

        /** WhatsApp row of a kind: "profile" (chat), "voip.call", "video.call". */
        Field wa(String kind) {
            for (Field f : wa) if (f.mime.endsWith(kind)) return f;
            return null;
        }
    }

    /** Turns any contact link (lookup / id / raw contact / old "people" link) into a contact id. -1 if not found. */
    static long resolve(Context c, Uri uri) {
        if (uri == null) return -1;
        try {
            ContentResolver cr = c.getContentResolver();
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (path.contains("raw_contacts") || path.startsWith("/people")) {
                long rawId = ContentUris.parseId(uri);
                try (Cursor cur = cr.query(ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawId),
                        new String[]{RawContacts.CONTACT_ID}, null, null, null)) {
                    if (cur != null && cur.moveToFirst()) return cur.getLong(0);
                }
                return -1;
            }
            if (path.contains("/data/")) {
                try (Cursor cur = cr.query(uri, new String[]{Data.CONTACT_ID}, null, null, null)) {
                    if (cur != null && cur.moveToFirst()) return cur.getLong(0);
                }
                return -1;
            }
            Uri u = Contacts.lookupContact(cr, uri);
            if (u != null) return ContentUris.parseId(u);
        } catch (RuntimeException ignored) {
        }
        return -1;
    }

    static Detail detail(Context c, long id) {
        if (!canRead(c) || id < 0) return null;
        ContentResolver cr = c.getContentResolver();
        Detail d = new Detail();
        d.id = id;
        try (Cursor cur = cr.query(ContentUris.withAppendedId(Contacts.CONTENT_URI, id),
                new String[]{Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.STARRED}, null, null, null)) {
            if (cur == null || !cur.moveToFirst()) return null;
            d.lookup = cur.getString(0);
            d.name = cur.getString(1);
            d.starred = cur.getInt(2) != 0;
        } catch (RuntimeException e) {
            return null;
        }
        try (Cursor cur = cr.query(RawContacts.CONTENT_URI, new String[]{RawContacts._ID, RawContacts.ACCOUNT_TYPE,
                        RawContacts.ACCOUNT_NAME},
                RawContacts.CONTACT_ID + "=? AND " + RawContacts.DELETED + "=0",
                new String[]{String.valueOf(id)}, null)) {
            while (cur != null && cur.moveToNext()) {
                Raw r = new Raw();
                r.id = cur.getLong(0);
                r.type = cur.getString(1);
                r.account = cur.getString(2);
                r.readOnly = Accounts.readOnly(c, r.type);
                d.raws.add(r);
            }
        } catch (RuntimeException ignored) {
        }
        Set<String> seen = new HashSet<>();
        List<Long> groupIds = new ArrayList<>();
        try (Cursor cur = cr.query(Data.CONTENT_URI, new String[]{Data._ID, Data.RAW_CONTACT_ID, Data.MIMETYPE,
                        "data1", "data2", "data3", "data4", Data.IS_SUPER_PRIMARY},
                Data.CONTACT_ID + "=?", new String[]{String.valueOf(id)}, null)) {
            while (cur != null && cur.moveToNext()) {
                String mime = cur.getString(2);
                String v = cur.getString(3);
                if (mime == null) continue;
                Field f = new Field();
                f.dataId = cur.getLong(0);
                f.rawId = cur.getLong(1);
                f.mime = mime;
                f.value = v == null ? "" : v.trim();
                f.type = cur.isNull(4) ? 0 : cur.getInt(4);
                f.customLabel = cur.getString(5);
                f.primary = cur.getInt(7) != 0;
                if (mime.equals(GroupMembership.CONTENT_ITEM_TYPE)) {
                    if (!cur.isNull(3)) groupIds.add(cur.getLong(3));
                    continue;
                }
                if (mime.startsWith("vnd.android.cursor.item/vnd.com.whatsapp")) {
                    f.label = f.customLabel == null ? "" : f.customLabel;   // "Message +91 98123 45678"
                    d.wa.add(f);
                    continue;
                }
                if (mime.equals(Organization.CONTENT_ITEM_TYPE)) {
                    if (d.company == null && !f.value.isEmpty()) d.company = f.value;
                    String t = cur.getString(6);
                    if (d.title == null && t != null && !t.trim().isEmpty()) d.title = t.trim();
                    continue;
                }
                if (f.value.isEmpty()) continue;
                if (mime.equals(Note.CONTENT_ITEM_TYPE)) {
                    if (d.note == null) d.note = f.value;
                    continue;
                }
                String dedupe = mime + "|" + (mime.equals(Phone.CONTENT_ITEM_TYPE) ? Num.key(f.value)
                        : f.value.toLowerCase(Locale.ROOT));
                if (!seen.add(dedupe)) {
                    if (f.primary) for (Field p : d.phones) if (Num.same(p.value, f.value)) p.primary = true;
                    continue;
                }
                switch (mime) {
                    case Phone.CONTENT_ITEM_TYPE:
                        f.label = str(Phone.getTypeLabel(c.getResources(), f.type, f.customLabel));
                        d.phones.add(f);
                        break;
                    case Email.CONTENT_ITEM_TYPE:
                        f.label = str(Email.getTypeLabel(c.getResources(), f.type, f.customLabel));
                        d.emails.add(f);
                        break;
                    case StructuredPostal.CONTENT_ITEM_TYPE:
                        f.label = str(StructuredPostal.getTypeLabel(c.getResources(), f.type, f.customLabel));
                        d.addresses.add(f);
                        break;
                    case Event.CONTENT_ITEM_TYPE:
                        f.label = f.type == Event.TYPE_BIRTHDAY ? "Birthday"
                                : str(Event.getTypeLabel(c.getResources(), f.type, f.customLabel));
                        d.events.add(f);
                        break;
                    case Website.CONTENT_ITEM_TYPE:
                        f.label = "Website";
                        d.websites.add(f);
                        break;
                    case Nickname.CONTENT_ITEM_TYPE:
                        f.label = "Nickname";
                        d.nicknames.add(f);
                        break;
                    case Relation.CONTENT_ITEM_TYPE:
                        f.label = str(Relation.getTypeLabel(c.getResources(), f.type, f.customLabel));
                        d.relations.add(f);
                        break;
                    default:
                        break;
                }
            }
        } catch (RuntimeException ignored) {
        }
        // put the default number first
        d.phones.sort((a, b) -> Boolean.compare(b.primary, a.primary));
        if (!groupIds.isEmpty()) d.groups.addAll(groupTitles(c, groupIds));
        if (d.name == null || d.name.trim().isEmpty()) {
            d.name = d.phones.isEmpty() ? "(No name)" : Num.pretty(d.phones.get(0).value);
        }
        return d;
    }

    private static String str(CharSequence s) {
        return s == null ? "" : s.toString();
    }

    private static List<String> groupTitles(Context c, List<Long> ids) {
        List<String> out = new ArrayList<>();
        StringBuilder in = new StringBuilder();
        for (Long g : ids) in.append(in.length() == 0 ? "" : ",").append(g);
        try (Cursor cur = c.getContentResolver().query(Groups.CONTENT_URI,
                new String[]{Groups.TITLE, Groups.SYSTEM_ID, Groups.AUTO_ADD},
                Groups._ID + " IN (" + in + ") AND " + Groups.DELETED + "=0", null, null)) {
            while (cur != null && cur.moveToNext()) {
                String t = cur.getString(0);
                if (t == null || cur.getString(1) != null || cur.getInt(2) != 0) continue;
                if (t.equalsIgnoreCase("Starred in Android") || t.equalsIgnoreCase("My Contacts")) continue;
                if (!out.contains(t)) out.add(t);
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    // ------------------------------------------------------------------ changes

    static boolean setStarred(Context c, long id, boolean on) {
        try {
            ContentValues v = new ContentValues();
            v.put(Contacts.STARRED, on ? 1 : 0);
            return c.getContentResolver().update(ContentUris.withAppendedId(Contacts.CONTENT_URI, id), v,
                    null, null) > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Makes this number the one used when "Call" is pressed. */
    static boolean setDefaultNumber(Context c, long dataId) {
        try {
            ContentValues v = new ContentValues();
            v.put(Data.IS_PRIMARY, 1);
            v.put(Data.IS_SUPER_PRIMARY, 1);
            return c.getContentResolver().update(ContentUris.withAppendedId(Data.CONTENT_URI, dataId), v,
                    null, null) > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Deletes the contact (also from Gmail at the next sync, like any contacts app). */
    static boolean delete(Context c, long id) {
        try {
            return c.getContentResolver().delete(ContentUris.withAppendedId(Contacts.CONTENT_URI, id),
                    null, null) > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static List<Long> rawIds(Context c, long contactId) {
        List<Long> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(RawContacts.CONTENT_URI, new String[]{RawContacts._ID},
                RawContacts.CONTACT_ID + "=? AND " + RawContacts.DELETED + "=0",
                new String[]{String.valueOf(contactId)}, null)) {
            while (cur != null && cur.moveToNext()) out.add(cur.getLong(0));
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    /**
     * Copies a phone-only contact into the Gmail account (all numbers, emails, address, photo …),
     * then removes the phone-only copy. WhatsApp's own copy is left alone.
     * Returns true if the contact is in Gmail afterwards.
     */
    static boolean moveToGmail(Context c, long contactId, Account acc) {
        if (acc == null || !canWrite(c)) return false;
        ContentResolver cr = c.getContentResolver();
        List<Long> src = new ArrayList<>();
        boolean starred = false;
        try (Cursor cur = cr.query(RawContacts.CONTENT_URI, new String[]{RawContacts._ID, RawContacts.ACCOUNT_TYPE,
                        RawContacts.STARRED},
                RawContacts.CONTACT_ID + "=? AND " + RawContacts.DELETED + "=0",
                new String[]{String.valueOf(contactId)}, null)) {
            while (cur != null && cur.moveToNext()) {
                String type = cur.getString(1);
                if (Accounts.isGoogle(type)) return true;                   // already in Gmail
                if (Accounts.readOnly(c, type)) continue;                   // WhatsApp etc.
                src.add(cur.getLong(0));
                starred |= cur.getInt(2) != 0;
            }
        } catch (RuntimeException e) {
            return false;
        }
        if (src.isEmpty()) return false;

        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        ops.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, acc.type)
                .withValue(RawContacts.ACCOUNT_NAME, acc.name)
                .withValue(RawContacts.STARRED, starred ? 1 : 0)
                .build());
        String[] cols = new String[17];
        cols[0] = Data.MIMETYPE;
        cols[1] = Data.IS_SUPER_PRIMARY;
        for (int i = 1; i <= 15; i++) cols[i + 1] = "data" + i;
        Set<String> seen = new HashSet<>();
        boolean haveName = false, havePhoto = false;
        for (long raw : src) {
            try (Cursor cur = cr.query(Data.CONTENT_URI, cols, Data.RAW_CONTACT_ID + "=?",
                    new String[]{String.valueOf(raw)}, null)) {
                while (cur != null && cur.moveToNext()) {
                    String mime = cur.getString(0);
                    if (mime == null || !STANDARD.contains(mime)) continue;
                    if (mime.equals(StructuredName.CONTENT_ITEM_TYPE)) {
                        if (haveName) continue;
                        haveName = true;
                    }
                    ContentProviderOperation.Builder b = ContentProviderOperation.newInsert(Data.CONTENT_URI)
                            .withValueBackReference(Data.RAW_CONTACT_ID, 0)
                            .withValue(Data.MIMETYPE, mime);
                    if (mime.equals(Photo.CONTENT_ITEM_TYPE)) {
                        byte[] img = cur.getBlob(16);                      // data15 = photo
                        if (img == null || havePhoto) continue;
                        havePhoto = true;
                        b.withValue(Photo.PHOTO, img);
                    } else {
                        String d1 = cur.getString(2);
                        String key = mime + "|" + (mime.equals(Phone.CONTENT_ITEM_TYPE) ? Num.key(d1) : d1);
                        if (!mime.equals(StructuredName.CONTENT_ITEM_TYPE) && !seen.add(key)) continue;
                        if (cur.getInt(1) != 0) {
                            b.withValue(Data.IS_PRIMARY, 1);
                            b.withValue(Data.IS_SUPER_PRIMARY, 1);
                        }
                        for (int i = 1; i <= 14; i++) {                    // data14 = photo file id: never copied
                            int col = i + 1;
                            if (i == 14 || cur.isNull(col)) continue;
                            if (cur.getType(col) == Cursor.FIELD_TYPE_BLOB) b.withValue("data" + i, cur.getBlob(col));
                            else b.withValue("data" + i, cur.getString(col));
                        }
                    }
                    ops.add(b.build());
                }
            } catch (RuntimeException e) {
                return false;
            }
        }
        for (long raw : src) {
            ops.add(ContentProviderOperation.newDelete(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw)).build());
        }
        try {
            cr.applyBatch(ContactsContract.AUTHORITY, ops);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Groups of contacts that look like the same person (same number, or exactly the same name). */
    static List<List<Item>> duplicates(Context c) {
        List<Item> all = list(c, false);
        Map<Long, Item> byId = new HashMap<>();
        Map<Long, Long> parent = new HashMap<>();
        for (Item it : all) {
            byId.put(it.id, it);
            parent.put(it.id, it.id);
        }
        Map<String, Long> firstWith = new HashMap<>();
        for (Item it : all) {
            List<String> keys = new ArrayList<>();
            for (String k : it.keys) if (k.length() >= 8) keys.add("n:" + k);
            String nm = it.name.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            if (nm.length() >= 3 && !nm.equals("(no name)")) keys.add("m:" + nm);
            for (String k : keys) {
                Long other = firstWith.putIfAbsent(k, it.id);
                if (other != null) union(parent, other, it.id);
            }
        }
        Map<Long, List<Item>> groups = new LinkedHashMap<>();
        for (Item it : all) {
            long root = find(parent, it.id);
            groups.computeIfAbsent(root, k -> new ArrayList<>()).add(it);
        }
        List<List<Item>> out = new ArrayList<>();
        for (List<Item> g : groups.values()) if (g.size() > 1) out.add(g);
        return out;
    }

    private static long find(Map<Long, Long> p, long x) {
        while (p.get(x) != x) {
            p.put(x, p.get(p.get(x)));
            x = p.get(x);
        }
        return x;
    }

    private static void union(Map<Long, Long> p, long a, long b) {
        long ra = find(p, a), rb = find(p, b);
        if (ra != rb) p.put(rb, ra);
    }

    /** Joins several contacts into one (like "Merge" in the phone's contacts app). Nothing is deleted. */
    static boolean join(Context c, List<Long> contactIds) {
        List<Long> raws = new ArrayList<>();
        for (long id : contactIds) raws.addAll(rawIds(c, id));
        if (raws.size() < 2) return false;
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        for (int i = 0; i < raws.size(); i++) {
            for (int j = i + 1; j < raws.size(); j++) {
                ops.add(ContentProviderOperation.newUpdate(AggregationExceptions.CONTENT_URI)
                        .withValue(AggregationExceptions.TYPE, AggregationExceptions.TYPE_KEEP_TOGETHER)
                        .withValue(AggregationExceptions.RAW_CONTACT_ID1, raws.get(i))
                        .withValue(AggregationExceptions.RAW_CONTACT_ID2, raws.get(j))
                        .build());
            }
        }
        try {
            c.getContentResolver().applyBatch(ContactsContract.AUTHORITY, ops);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** vCard link for one contact (for Share). */
    static Uri vcard(String lookup) {
        return Uri.withAppendedPath(Contacts.CONTENT_VCARD_URI, lookup);
    }

    /** vCard link for many contacts (for "Save a backup file"). */
    static Uri vcards(List<Item> items) {
        StringBuilder b = new StringBuilder();
        for (Item it : items) {
            if (it.lookup == null) continue;
            if (b.length() > 0) b.append(':');
            b.append(it.lookup);
        }
        return Uri.withAppendedPath(Contacts.CONTENT_MULTI_VCARD_URI, Uri.encode(b.toString()));
    }

    /** Name for a phone number (null if not saved) and its contact id. */
    static long[] idFor(Context c, String number) {
        if (number == null || number.trim().isEmpty() || !canRead(c)) return null;
        Uri u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number.trim()));
        try (Cursor cur = c.getContentResolver().query(u, new String[]{ContactsContract.PhoneLookup._ID},
                null, null, null)) {
            if (cur != null && cur.moveToFirst()) return new long[]{cur.getLong(0)};
        } catch (RuntimeException ignored) {
        }
        return null;
    }
}
