package com.shivarghya.contacts;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.ContactsContract;
import android.widget.Toast;

/** Things a contact can do: call, SMS, WhatsApp chat / voice call / video call, email, map, share, copy. */
final class Act {
    private Act() {}

    static final int REQ_CALL = 77;
    private static String pendingCall;

    /** Calls through the phone app (Private Dialer). */
    static void call(Activity a, String number) {
        if (number == null || number.trim().isEmpty()) return;
        if (a.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            pendingCall = number;
            a.requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, REQ_CALL);
            return;
        }
        try {
            a.startActivity(new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number.trim(), null)));
        } catch (RuntimeException e) {
            try {
                a.startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number.trim(), null)));
            } catch (RuntimeException e2) {
                toast(a, "Could not start the call");
            }
        }
    }

    /** Call it after the CALL_PHONE permission answer comes back. */
    static void onPermission(Activity a, int req, int[] results) {
        if (req != REQ_CALL) return;
        String n = pendingCall;
        pendingCall = null;
        if (n == null) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) call(a, n);
        else {
            try {
                a.startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n.trim(), null)));
            } catch (RuntimeException ignored) {
            }
        }
    }

    /** Opens the SMS app (Private Messages) on a chat with this number. */
    static void sms(Context c, String number) {
        try {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number.trim(), null));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (RuntimeException e) {
            toast(c, "No SMS app found");
        }
    }

    static String whatsappPackage(Context c) {
        PackageManager pm = c.getPackageManager();
        for (String p : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            try {
                pm.getPackageInfo(p, 0);
                return p;
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        return null;
    }

    /**
     * WhatsApp chat / voice call / video call. Uses the contact's own WhatsApp entry when there is one
     * (that's how the phone's contacts app does it), otherwise opens the chat by number.
     */
    static void whatsapp(Context c, Store.Field waRow, String number) {
        if (waRow != null) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, waRow.dataId), waRow.mime);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        String pkg = whatsappPackage(c);
        if (pkg == null) {
            toast(c, "WhatsApp is not installed");
            return;
        }
        if (number == null) return;
        String e = Num.digits(Num.e164(number));
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=" + e));
            i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (RuntimeException ex) {
            toast(c, "Could not open WhatsApp");
        }
    }

    static void email(Context c, String address) {
        try {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (RuntimeException e) {
            toast(c, "No email app found");
        }
    }

    static void map(Context c, String address) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(address)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (RuntimeException e) {
            toast(c, "No maps app found");
        }
    }

    static void web(Context c, String url) {
        try {
            String u = url.contains("://") ? url : "https://" + url;
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (RuntimeException e) {
            toast(c, "Could not open the website");
        }
    }

    /** Shares the contact card (.vcf) — to WhatsApp, SMS, Bluetooth … */
    static void share(Context c, Store.Detail d) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(ContactsContract.Contacts.CONTENT_VCARD_TYPE);
            i.putExtra(Intent.EXTRA_STREAM, Store.vcard(d.lookup));
            StringBuilder text = new StringBuilder(d.name);
            for (Store.Field f : d.phones) text.append('\n').append(f.value);
            i.putExtra(Intent.EXTRA_TEXT, text.toString());
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(i, "Share " + d.name);
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(chooser);
        } catch (RuntimeException e) {
            toast(c, "Could not share");
        }
    }

    /** Shares just the name and number as text (easier to read in WhatsApp). */
    static void shareText(Context c, Store.Detail d) {
        StringBuilder text = new StringBuilder(d.name);
        for (Store.Field f : d.phones) text.append('\n').append(Num.pretty(f.value));
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.toString());
        Intent chooser = Intent.createChooser(i, "Share " + d.name);
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(chooser);
        } catch (RuntimeException e) {
            toast(c, "Could not share");
        }
    }

    static void copy(Context c, String label, String text) {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
        toast(c, "Copied");
    }

    static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
    }

    static void openContact(Context c, long id) {
        Intent i = new Intent(c, ContactActivity.class).putExtra(ContactActivity.EXTRA_ID, id);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    /** New contact with this number already filled in. */
    static void addContact(Context c, String number) {
        Intent i = new Intent(c, EditActivity.class).putExtra(ContactsContract.Intents.Insert.PHONE, number);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }
}
