package com.shivarghya.contacts;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.SyncAdapterType;
import android.database.Cursor;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.ContactsContract.RawContacts;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Baba's Gmail (Google) account on the phone: which one new contacts are saved to,
 * and its contact sync (the phone's own Google sync uploads them — this app never goes online).
 */
final class Accounts {
    private Accounts() {}

    static final String GOOGLE = "com.google";
    private static final String PREFS = "prefs", KEY = "save_account";
    /** Value of the "save to" setting that means "this phone only". */
    static final String PHONE_ONLY = "-";

    private static Set<String> uploadTypes;

    /** All Google accounts on the phone (from Android's account list and from the contacts themselves). */
    static List<Account> google(Context c) {
        Map<String, Account> out = new LinkedHashMap<>();
        try {
            for (Account a : AccountManager.get(c).getAccountsByType(GOOGLE)) out.put(a.name, a);
        } catch (RuntimeException ignored) {
        }
        try (Cursor cur = c.getContentResolver().query(RawContacts.CONTENT_URI,
                new String[]{RawContacts.ACCOUNT_NAME},
                RawContacts.ACCOUNT_TYPE + "=? AND " + RawContacts.DELETED + "=0", new String[]{GOOGLE}, null)) {
            while (cur != null && cur.moveToNext()) {
                String n = cur.getString(0);
                if (n != null && !out.containsKey(n)) out.put(n, new Account(n, GOOGLE));
            }
        } catch (RuntimeException ignored) {
        }
        return new ArrayList<>(out.values());
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Where new contacts go: the chosen Gmail account, else the first one. Null = this phone only. */
    static Account saveTo(Context c) {
        String want = prefs(c).getString(KEY, null);
        if (PHONE_ONLY.equals(want)) return null;
        List<Account> all = google(c);
        for (Account a : all) if (a.name.equals(want)) return a;
        return all.isEmpty() ? null : all.get(0);
    }

    /** The Gmail account to show in the Gmail tab (even if new contacts are set to "phone only"). */
    static Account main(Context c) {
        String want = prefs(c).getString(KEY, null);
        List<Account> all = google(c);
        for (Account a : all) if (a.name.equals(want)) return a;
        return all.isEmpty() ? null : all.get(0);
    }

    static void setSaveTo(Context c, String accountNameOrPhoneOnly) {
        prefs(c).edit().putString(KEY, accountNameOrPhoneOnly).apply();
    }

    static boolean isGoogle(String type) {
        return GOOGLE.equals(type);
    }

    /**
     * Raw contacts that belong to apps (WhatsApp, Telegram …) can't be edited — the app would
     * overwrite them. Google, phone, SIM and other "uploading" accounts can.
     */
    static boolean readOnly(Context c, String type) {
        if (type == null || isGoogle(type)) return false;
        String t = type.toLowerCase(Locale.ROOT);
        if (t.contains("whatsapp") || t.contains("telegram") || t.contains("viber") || t.contains("signal")
                || t.contains("truecaller") || t.contains("skype") || t.contains("linkedin")
                || t.contains("facebook") || t.contains("duo") || t.contains("meet")) return true;
        if (t.contains("local") || t.contains("phone") || t.contains("sim") || t.contains("xiaomi")
                || t.contains("device")) return false;
        return !uploadTypes(c).contains(type);
    }

    private static synchronized Set<String> uploadTypes(Context c) {
        if (uploadTypes == null) {
            uploadTypes = new HashSet<>();
            try {
                for (SyncAdapterType s : ContentResolver.getSyncAdapterTypes()) {
                    if (ContactsContract.AUTHORITY.equals(s.authority) && s.supportsUploading()) {
                        uploadTypes.add(s.accountType);
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        return uploadTypes;
    }

    /** "Gmail", "Phone", "SIM", "WhatsApp" … */
    static String label(String type) {
        if (type == null) return "Phone";
        if (isGoogle(type)) return "Gmail";
        String t = type.toLowerCase(Locale.ROOT);
        if (t.contains("w4b")) return "WhatsApp Business";
        if (t.contains("whatsapp")) return "WhatsApp";
        if (t.contains("telegram")) return "Telegram";
        if (t.contains("sim")) return "SIM";
        if (t.contains("xiaomi")) return "Mi account";
        if (t.contains("local") || t.contains("phone") || t.contains("device")) return "Phone";
        return type;
    }

    // ---- Google contact sync ----

    static boolean masterSyncOn() {
        try {
            return ContentResolver.getMasterSyncAutomatically();
        } catch (RuntimeException e) {
            return true;
        }
    }

    static boolean contactSyncOn(Account a) {
        try {
            return ContentResolver.getSyncAutomatically(a, ContactsContract.AUTHORITY);
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** Switches on the phone's auto-sync and Gmail contact sync. Returns false if Android refused. */
    static boolean turnSyncOn(Account a) {
        try {
            if (!ContentResolver.getMasterSyncAutomatically()) ContentResolver.setMasterSyncAutomatically(true);
            ContentResolver.setIsSyncable(a, ContactsContract.AUTHORITY, 1);
            ContentResolver.setSyncAutomatically(a, ContactsContract.AUTHORITY, true);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Ask Google to upload / download contacts right now. */
    static boolean syncNow(Account a) {
        try {
            Bundle b = new Bundle();
            b.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true);
            b.putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true);
            ContentResolver.requestSync(a, ContactsContract.AUTHORITY, b);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean syncing(Account a) {
        try {
            return ContentResolver.isSyncActive(a, ContactsContract.AUTHORITY)
                    || ContentResolver.isSyncPending(a, ContactsContract.AUTHORITY);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
