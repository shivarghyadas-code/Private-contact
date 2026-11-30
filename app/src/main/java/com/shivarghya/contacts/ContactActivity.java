package com.shivarghya.contacts;

import android.accounts.Account;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One contact: photo, numbers, email, address, birthday, notes, call history, SMS and WhatsApp messages. */
public class ContactActivity extends Activity {

    static final String EXTRA_ID = "contact_id";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private long id = -1;
    private Store.Detail d;
    private LinearLayout body;
    private ContentObserver observer;
    private final Runnable reload = this::load;
    // how many rows of each history list are shown
    private int callsShown = 8, smsShown = 5, waShown = 8;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Ui.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 32));
        sv.addView(body);
        setContentView(sv);
        observer = new ContentObserver(main) {
            @Override
            public void onChange(boolean self) {
                main.removeCallbacks(reload);
                main.postDelayed(reload, 500);
            }
        };
        readIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readIntent(intent);
    }

    private void readIntent(Intent i) {
        id = i.getLongExtra(EXTRA_ID, -1);
        if (id < 0 && i.getData() != null) {
            android.net.Uri uri = i.getData();
            io.execute(() -> {
                long found = Store.resolve(this, uri);
                main.post(() -> {
                    id = found;
                    load();
                });
            });
            return;
        }
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            getContentResolver().registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer);
        } catch (RuntimeException ignored) {
        }
        if (d != null) load();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(observer);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        Act.onPermission(this, req, results);
    }

    private void load() {
        if (!Store.canRead(this)) {
            showMissing("Allow contacts permission in Private Contacts first.");
            return;
        }
        long cid = id;
        io.execute(() -> {
            Store.Detail det = Store.detail(this, cid);
            List<History.Call> calls = det == null ? new ArrayList<>() : History.forNumbers(this, det.numberKeys(), 200);
            List<History.Sms> sms = det == null ? new ArrayList<>() : History.sms(this, det.numberKeys(), 100);
            List<WaDb.Msg> wa = det == null ? new ArrayList<>()
                    : WaDb.get(this).forContact(det.name, det.numberKeys(), 200);
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (det == null) {
                    showMissing("This contact was deleted or can't be found.");
                    return;
                }
                d = det;
                paint(calls, sms, wa);
            });
        });
    }

    private void showMissing(String why) {
        body.removeAllViews();
        body.addView(topBar(false));
        TextView t = Ui.text(this, why, 18, Ui.GREY);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 80), 0, 0);
        body.addView(t);
    }

    // ------------------------------------------------------------------ layout

    private LinearLayout topBar(boolean full) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        Button back = Ui.button(this, "←", Ui.BG, Ui.DARK);
        back.setTextSize(24);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 48)));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (full) {
            Button star = Ui.button(this, d.starred ? "⭐" : "☆", Ui.BG, d.starred ? Ui.ORANGE : Ui.GREY);
            star.setTextSize(24);
            star.setOnClickListener(v -> {
                boolean on = !d.starred;
                io.execute(() -> Store.setStarred(this, d.id, on));
                Act.toast(this, on ? "Added to favourites" : "Removed from favourites");
            });
            bar.addView(star, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 48)));
            Button edit = Ui.button(this, "✏️ Edit", Ui.LIGHT, Ui.DARK);
            edit.setOnClickListener(v -> startActivity(new Intent(this, EditActivity.class)
                    .putExtra(EditActivity.EXTRA_ID, d.id)));
            bar.addView(edit, Ui.margins(this, -2, Ui.dp(this, 44), 4, 0, 4, 0));
            Button more = Ui.button(this, "⋮", Ui.BG, Ui.DARK);
            more.setTextSize(24);
            more.setOnClickListener(v -> moreMenu());
            bar.addView(more, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        }
        return bar;
    }

    private void paint(List<History.Call> calls, List<History.Sms> sms, List<WaDb.Msg> wa) {
        body.removeAllViews();
        body.addView(topBar(true));

        // header: photo, name, where it is saved
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView av = Ui.avatar(this, d.name, false, 104);
        head.addView(av);
        Photos.forget(d.id);
        Photos.bind(this, av, d.id, true);
        TextView name = Ui.bold(this, d.name, 27, Ui.DARK);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, Ui.dp(this, 10), 0, 0);
        head.addView(name);
        if (d.company != null || d.title != null) {
            String org = d.title != null && d.company != null ? d.title + ", " + d.company
                    : d.title != null ? d.title : d.company;
            head.addView(Ui.text(this, org, 16, Ui.GREY));
        }
        String gmail = d.gmailAccount();
        TextView where = gmail != null
                ? Ui.tag(this, "☁️ Saved in Gmail: " + gmail, Ui.GREEN, Ui.GREEN_BG)
                : Ui.tag(this, "📱 Only on this phone — not backed up", Ui.ORANGE, Ui.YELLOW_BG);
        head.addView(where, Ui.margins(this, -2, -2, 0, 10, 0, 0));
        if (gmail == null && canMove()) {
            Button save = Ui.button(this, "☁️ Save in Gmail", Ui.ORANGE, Ui.WHITE);
            save.setOnClickListener(v -> moveToGmail());
            head.addView(save, Ui.margins(this, -2, Ui.dp(this, 42), 0, 10, 0, 0));
        }
        body.addView(head, Ui.margins(this, -1, -2, 0, 4, 0, 8));

        // big action buttons
        String first = d.phones.isEmpty() ? null : d.phones.get(0).value;
        Store.Field waChat = d.wa("profile"), waVoice = d.wa("voip.call"), waVideo = d.wa("video.call");
        boolean hasWa = Act.whatsappPackage(this) != null;
        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        actions.addView(Ui.action(this, "📞", "Call", Ui.GREEN, first == null ? null : v -> pickNumber("Call", n -> Act.call(this, n))));
        actions.addView(Ui.action(this, "✉️", "SMS", Ui.BLUE, first == null ? null : v -> pickNumber("SMS", n -> Act.sms(this, n))));
        actions.addView(Ui.action(this, "💬", "WhatsApp", Ui.WA_GREEN,
                hasWa && (waChat != null || first != null) ? v -> Act.whatsapp(this, waChat, first) : null));
        actions.addView(Ui.action(this, "🎥", "Video", Ui.WA_GREEN,
                waVideo != null ? v -> Act.whatsapp(this, waVideo, first) : null));
        body.addView(actions);
        if (waVoice != null) {
            Button waCall = Ui.button(this, "WhatsApp voice call", Ui.GREEN_BG, Ui.WA_GREEN);
            waCall.setOnClickListener(v -> Act.whatsapp(this, waVoice, first));
            body.addView(waCall, Ui.margins(this, -1, Ui.dp(this, 44), 8, 8, 8, 0));
        }

        // numbers
        if (!d.phones.isEmpty()) {
            body.addView(Ui.section(this, "PHONE NUMBERS"));
            LinearLayout card = Ui.card(this, Ui.WHITE);
            for (Store.Field f : d.phones) card.addView(numberRow(f));
            body.addView(card);
        }
        infoCard("EMAIL", d.emails, f -> Act.email(this, f.value));
        infoCard("ADDRESS", d.addresses, f -> Act.map(this, f.value));
        List<Store.Field> events = new ArrayList<>(d.events);
        for (Store.Field f : events) f.value = prettyDate(f.value);
        infoCard("BIRTHDAY & DATES", events, null);
        infoCard("WEBSITE", d.websites, f -> Act.web(this, f.value));
        infoCard("NICKNAME", d.nicknames, null);
        infoCard("RELATIONS", d.relations, null);
        if (d.note != null) {
            body.addView(Ui.section(this, "NOTES"));
            LinearLayout card = Ui.card(this, Ui.WHITE);
            card.addView(Ui.text(this, d.note, 17, Ui.DARK));
            body.addView(card);
        }
        if (!d.groups.isEmpty()) {
            body.addView(Ui.section(this, "LABELS"));
            LinearLayout card = Ui.card(this, Ui.WHITE);
            card.addView(Ui.text(this, TextUtils.join(", ", d.groups), 17, Ui.DARK));
            body.addView(card);
        }

        // call history
        body.addView(Ui.section(this, "CALL HISTORY  (" + calls.size() + (calls.size() >= 200 ? "+" : "") + ")"));
        LinearLayout callCard = Ui.card(this, Ui.WHITE);
        if (calls.isEmpty()) {
            callCard.addView(Ui.text(this, History.canReadCalls(this) ? "No calls with " + d.name
                    : "Allow call history permission to see calls.", 16, Ui.GREY));
        } else {
            long talk = 0;
            for (History.Call c : calls) talk += c.duration;
            callCard.addView(Ui.text(this, "Talked " + Ui.duration(talk) + " in total", 14, Ui.GREY));
            for (int i = 0; i < Math.min(callsShown, calls.size()); i++) callCard.addView(callRow(calls.get(i)));
            if (calls.size() > callsShown) callCard.addView(moreButton(() -> {
                callsShown += 30;
                paint(calls, sms, wa);
            }));
        }
        body.addView(callCard);

        // WhatsApp messages
        body.addView(Ui.section(this, "WHATSAPP MESSAGES  (" + wa.size() + ")"));
        LinearLayout waCard = Ui.card(this, Ui.WHITE);
        if (wa.isEmpty()) {
            waCard.addView(Ui.text(this, WaDb.listening(this)
                    ? "No WhatsApp messages from " + d.name + " saved yet."
                    : "Turn on WhatsApp messages in the WhatsApp tab to save messages here.", 16, Ui.GREY));
        } else {
            for (int i = 0; i < Math.min(waShown, wa.size()); i++) waCard.addView(waRow(wa.get(i)));
            if (wa.size() > waShown) waCard.addView(moreButton(() -> {
                waShown += 30;
                paint(calls, sms, wa);
            }));
        }
        if (hasWa && (waChat != null || first != null)) {
            Button open = Ui.button(this, "Open chat in WhatsApp", Ui.GREEN_BG, Ui.WA_GREEN);
            open.setOnClickListener(v -> Act.whatsapp(this, waChat, first));
            waCard.addView(open, Ui.margins(this, -2, Ui.dp(this, 40), 0, 10, 0, 0));
        }
        body.addView(waCard);

        // SMS
        body.addView(Ui.section(this, "SMS  (" + sms.size() + (sms.size() >= 100 ? "+" : "") + ")"));
        LinearLayout smsCard = Ui.card(this, Ui.WHITE);
        if (sms.isEmpty()) {
            smsCard.addView(Ui.text(this, History.canReadSms(this) ? "No SMS with " + d.name
                    : "Allow SMS permission to see messages.", 16, Ui.GREY));
        } else {
            for (int i = 0; i < Math.min(smsShown, sms.size()); i++) smsCard.addView(smsRow(sms.get(i)));
            if (sms.size() > smsShown) smsCard.addView(moreButton(() -> {
                smsShown += 20;
                paint(calls, sms, wa);
            }));
        }
        body.addView(smsCard);

        // accounts this contact lives in
        body.addView(Ui.section(this, "SAVED IN"));
        LinearLayout acc = Ui.card(this, Ui.WHITE);
        for (Store.Raw r : d.raws) {
            String line = Accounts.label(r.type) + (r.account != null && !r.account.equals(r.type)
                    && Accounts.isGoogle(r.type) ? ": " + r.account : "");
            acc.addView(Ui.text(this, "• " + line, 16, Accounts.isGoogle(r.type) ? Ui.GREEN : Ui.DARK));
        }
        body.addView(acc);

        Button del = Ui.button(this, "🗑 Delete contact", Ui.WHITE, Ui.RED);
        del.setOnClickListener(v -> confirmDelete());
        body.addView(del, Ui.margins(this, -1, Ui.dp(this, 48), 0, 20, 0, 0));
    }

    interface FieldTap {
        void on(Store.Field f);
    }

    interface NumberTap {
        void on(String number);
    }

    private void infoCard(String title, List<Store.Field> fields, FieldTap tap) {
        if (fields.isEmpty()) return;
        body.addView(Ui.section(this, title));
        LinearLayout card = Ui.card(this, Ui.WHITE);
        for (Store.Field f : fields) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            TextView v = Ui.text(this, f.value, 18, tap != null ? Ui.BLUE : Ui.DARK);
            row.addView(v);
            if (!f.label.isEmpty()) row.addView(Ui.text(this, f.label, 14, Ui.GREY));
            if (tap != null) row.setOnClickListener(x -> tap.on(f));
            row.setOnLongClickListener(x -> {
                Act.copy(this, title, f.value);
                return true;
            });
            card.addView(row);
        }
        body.addView(card);
    }

    private View numberRow(Store.Field f) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.bold(this, Num.pretty(f.value), 20, Ui.DARK));
        String label = f.label + (f.primary && d.phones.size() > 1 ? "  ·  default" : "");
        col.addView(Ui.text(this, label, 14, Ui.GREY));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(smallButton("✉️", Ui.BLUE_BG, v -> Act.sms(this, f.value)));
        row.addView(smallButton("📞", Ui.GREEN_BG, v -> Act.call(this, f.value)));
        row.setOnClickListener(v -> Act.call(this, f.value));
        row.setOnLongClickListener(v -> {
            List<String> items = new ArrayList<>();
            items.add("📋  Copy number");
            items.add("💬  WhatsApp this number");
            if (d.phones.size() > 1 && !f.primary) items.add("✔️  Use this number when calling");
            new AlertDialog.Builder(this).setTitle(Num.pretty(f.value))
                    .setItems(items.toArray(new String[0]), (dlg, w) -> {
                        if (w == 0) Act.copy(this, "Number", f.value);
                        else if (w == 1) Act.whatsapp(this, null, f.value);
                        else io.execute(() -> Store.setDefaultNumber(this, f.dataId));
                    }).show();
            return true;
        });
        return row;
    }

    private TextView smallButton(String icon, int bg, View.OnClickListener l) {
        TextView b = Ui.text(this, icon, 20, Ui.WHITE);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.ripple(bg, Ui.dp(this, 24)));
        int s = Ui.dp(this, 48);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.leftMargin = Ui.dp(this, 8);
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private View callRow(History.Call c) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        TextView type = Ui.bold(this, History.label(c.type), 15, History.color(c.type));
        row.addView(type, new LinearLayout.LayoutParams(Ui.dp(this, 112), -2));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(this, Ui.full(c.date), 16, Ui.DARK));
        String sub = (c.duration > 0 ? Ui.duration(c.duration) : c.type == CallLog.Calls.OUTGOING_TYPE ? "Not answered" : "")
                + (d.phones.size() > 1 ? "  ·  " + Num.pretty(c.number) : "");
        if (!sub.trim().isEmpty()) col.addView(Ui.text(this, sub, 14, Ui.GREY));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private View waRow(WaDb.Msg m) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        boolean mine = "You".equals(m.sender);
        row.setBackground(Ui.round(mine ? 0xFFDCF8C6 : Ui.BG, Ui.dp(this, 12)));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        String head = mine ? "You" : m.group ? "In group: " + m.chat : d.name;
        row.addView(Ui.bold(this, head, 13, m.group ? Ui.BLUE : Ui.WA_GREEN));
        row.addView(Ui.text(this, m.text, 17, Ui.DARK));
        TextView t = Ui.text(this, Ui.full(m.time), 12, Ui.GREY);
        t.setGravity(Gravity.END);
        row.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 8);
        row.setLayoutParams(lp);
        row.setOnLongClickListener(v -> {
            Act.copy(this, "Message", m.text);
            return true;
        });
        return row;
    }

    private View smsRow(History.Sms s) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(Ui.round(s.sent ? Ui.OUT_BUBBLE : Ui.BG, Ui.dp(this, 12)));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        row.addView(Ui.bold(this, s.sent ? "You" : d.name, 13, s.sent ? Ui.BLUE : Ui.DARK));
        TextView body = Ui.text(this, s.body, 16, Ui.DARK);
        body.setMaxLines(6);
        body.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(body);
        TextView t = Ui.text(this, Ui.full(s.date), 12, Ui.GREY);
        t.setGravity(Gravity.END);
        row.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 8);
        row.setLayoutParams(lp);
        row.setOnClickListener(v -> Act.sms(this, s.number));
        return row;
    }

    private Button moreButton(Runnable r) {
        Button b = Ui.button(this, "Show more", Ui.LIGHT, Ui.BLUE);
        b.setOnClickListener(v -> r.run());
        b.setLayoutParams(Ui.margins(this, -2, Ui.dp(this, 40), 0, 10, 0, 0));
        return b;
    }

    /** With 2+ numbers, ask which one. */
    private void pickNumber(String what, NumberTap then) {
        if (d.phones.size() == 1) {
            then.on(d.phones.get(0).value);
            return;
        }
        String[] items = new String[d.phones.size()];
        for (int i = 0; i < items.length; i++) {
            Store.Field f = d.phones.get(i);
            items[i] = Num.pretty(f.value) + "   (" + f.label + ")";
        }
        new AlertDialog.Builder(this).setTitle(what + " " + d.name)
                .setItems(items, (dlg, w) -> then.on(d.phones.get(w).value)).show();
    }

    private static String prettyDate(String v) {
        try {
            if (v.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
                Date dt = new SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).parse(v.substring(0, 10));
                return new SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(dt);
            }
            if (v.matches("--\\d{2}-\\d{2}")) {
                Date dt = new SimpleDateFormat("MM-dd", Locale.ENGLISH).parse(v.substring(2));
                return new SimpleDateFormat("d MMMM", Locale.ENGLISH).format(dt);
            }
        } catch (Exception ignored) {
        }
        return v;
    }

    private boolean canMove() {
        for (Store.Raw r : d.raws) if (!r.readOnly && !Accounts.isGoogle(r.type)) return true;
        return false;
    }

    private void moveToGmail() {
        Account acc = Accounts.main(this);
        if (acc == null) {
            Act.toast(this, "Add a Gmail account first (Gmail tab)");
            return;
        }
        io.execute(() -> {
            long contactId = d.id;
            boolean ok = Store.moveToGmail(this, contactId, acc);
            if (ok) Accounts.syncNow(acc);
            // the contact id can change after moving: find it again by number
            String num = d.phones.isEmpty() ? null : d.phones.get(0).value;
            long[] again = num == null ? null : Store.idFor(this, num);
            main.post(() -> {
                Act.toast(this, ok ? "Saved in Gmail ☁️" : "Could not save in Gmail");
                if (again != null) id = again[0];
                load();
            });
        });
    }

    private void moreMenu() {
        List<String> items = new ArrayList<>();
        List<Runnable> run = new ArrayList<>();
        items.add("📤  Share contact card");
        run.add(() -> Act.share(this, d));
        items.add("📝  Share name & number as text");
        run.add(() -> Act.shareText(this, d));
        if (d.gmailAccount() == null && canMove()) {
            items.add("☁️  Save in Gmail");
            run.add(this::moveToGmail);
        }
        items.add("🗑  Delete");
        run.add(this::confirmDelete);
        new AlertDialog.Builder(this).setItems(items.toArray(new String[0]), (dlg, w) -> run.get(w).run()).show();
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle("Delete " + d.name + "?")
                .setMessage("The contact is removed from this phone and from Gmail.")
                .setPositiveButton("Delete", (dlg, w) -> io.execute(() -> {
                    boolean ok = Store.delete(this, d.id);
                    main.post(() -> {
                        Act.toast(this, ok ? "Deleted" : "Could not delete");
                        if (ok) finish();
                    });
                }))
                .setNegativeButton("Cancel", null)
                .show();
    }
}
