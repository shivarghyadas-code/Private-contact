package com.shivarghya.contacts;

import android.Manifest;
import android.accounts.Account;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Home: Contacts, Favourites, History, WhatsApp, Gmail. */
public class MainActivity extends Activity {

    static final int T_CONTACTS = 0, T_FAV = 1, T_HISTORY = 2, T_WA = 3, T_GMAIL = 4;
    private static final int REQ_PERMS = 1, REQ_EXPORT = 2;
    private static final String[] PERMS = {Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.GET_ACCOUNTS, Manifest.permission.READ_CALL_LOG, Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_SMS};

    private int tab = T_CONTACTS;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Button[] tabButtons = new Button[5];
    private final View[] pages = new View[5];
    private FrameLayout content;
    private LinearLayout setupBox;
    private ContentObserver observer;
    private final Runnable reload = this::reloadAll;
    private SharedPreferences prefs;

    // contacts
    private List<Store.Item> contacts = new ArrayList<>();
    private final Ui.RowAdapter contactsAdapter = new Ui.RowAdapter(this::bindContactRow);
    private EditText search;
    private TextView contactsInfo;
    private int filter;                     // 0 all, 1 in Gmail, 2 not in Gmail
    private final Button[] filterButtons = new Button[3];
    // favourites
    private final Ui.RowAdapter favAdapter = new Ui.RowAdapter(this::bindFavRow);
    // history
    private final Ui.RowAdapter historyAdapter = new Ui.RowAdapter(o -> o instanceof String
            ? Rows.empty(this, (String) o) : callRow((History.Call) o));
    private boolean missedOnly;
    private Button allBtn, missedBtn;
    // whatsapp
    private final Ui.RowAdapter waAdapter = new Ui.RowAdapter(o -> o instanceof View ? (View) o : chatRow((WaDb.Chat) o));
    // gmail
    private LinearLayout gmailBody;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("prefs", MODE_PRIVATE);
        if (state != null) tab = state.getInt("tab", T_CONTACTS);
        getWindow().setStatusBarColor(Ui.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        setupBox = new LinearLayout(this);
        setupBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(setupBox);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        pages[T_CONTACTS] = buildContacts();
        pages[T_FAV] = buildFavourites();
        pages[T_HISTORY] = buildHistory();
        pages[T_WA] = buildWhatsApp();
        pages[T_GMAIL] = buildGmail();
        for (View p : pages) content.addView(p);

        LinearLayout bar = new LinearLayout(this);
        bar.setBackgroundColor(Ui.WHITE);
        bar.setElevation(Ui.dp(this, 8));
        bar.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        String[] names = {"👤\nContacts", "⭐\nFavourites", "🕘\nHistory", "💬\nWhatsApp", "✉️\nGmail"};
        for (int i = 0; i < 5; i++) {
            final int t = i;
            Button b = Ui.button(this, names[i], Ui.WHITE, Ui.GREY);
            b.setTextSize(13);
            b.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            b.setOnClickListener(v -> show(t));
            tabButtons[i] = b;
            bar.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(this, 62), 1));
        }
        root.addView(bar);
        setContentView(root);

        observer = new ContentObserver(main) {
            @Override
            public void onChange(boolean self) {
                main.removeCallbacks(reload);
                main.postDelayed(reload, 600);
            }
        };
        show(tab);
        askPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            getContentResolver().registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer);
            if (History.canReadCalls(this)) {
                getContentResolver().registerContentObserver(CallLog.Calls.CONTENT_URI, true, observer);
            }
        } catch (RuntimeException ignored) {
        }
        refreshSetup();
        reloadAll();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(observer);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    public void onBackPressed() {
        if (tab == T_CONTACTS && search != null && search.length() > 0) {
            search.setText("");
            return;
        }
        if (tab != T_CONTACTS) {
            show(T_CONTACTS);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    private void show(int t) {
        tab = t;
        for (int i = 0; i < 5; i++) {
            pages[i].setVisibility(i == t ? View.VISIBLE : View.GONE);
            tabButtons[i].setTextColor(i == t ? Ui.BLUE : Ui.GREY);
            tabButtons[i].setBackground(Ui.ripple(i == t ? Ui.BLUE_BG : Ui.WHITE, Ui.dp(this, 16)));
        }
        if (t == T_HISTORY) loadHistory();
        if (t == T_WA) loadWhatsApp();
        if (t == T_GMAIL) loadGmail();
        if (t == T_FAV) loadFavourites();
    }

    private void reloadAll() {
        History.clearNames();
        loadContacts();
        if (tab == T_FAV) loadFavourites();
        if (tab == T_HISTORY) loadHistory();
        if (tab == T_GMAIL) loadGmail();
        if (tab == T_WA) loadWhatsApp();
    }

    // ------------------------------------------------------------------ permissions / setup

    private void askPermissions() {
        List<String> missing = new ArrayList<>();
        for (String p : PERMS) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        Act.onPermission(this, req, results);
        if (req == REQ_PERMS) {
            refreshSetup();
            try {
                if (History.canReadCalls(this)) {
                    getContentResolver().unregisterContentObserver(observer);
                    getContentResolver().registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer);
                    getContentResolver().registerContentObserver(CallLog.Calls.CONTENT_URI, true, observer);
                }
            } catch (RuntimeException ignored) {
            }
            reloadAll();
        }
    }

    private void refreshSetup() {
        setupBox.removeAllViews();
        if (!Store.canRead(this) || !Store.canWrite(this)) {
            LinearLayout card = Ui.card(this, Ui.YELLOW_BG);
            card.addView(Ui.bold(this, "Allow Private Contacts to use the contacts", 17, Ui.DARK));
            card.addView(Ui.text(this, "Needed to show, add and edit contacts, and to save them in Gmail.", 15, Ui.GREY));
            Button b = Ui.button(this, "Allow", Ui.BLUE, Ui.WHITE);
            b.setOnClickListener(v -> {
                askPermissions();
                if (!shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
                        && !Store.canRead(this)) openAppSettings();
            });
            card.addView(b, Ui.margins(this, LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 44), 0, 10, 0, 0));
            setupBox.addView(card, Ui.margins(this, -1, -2, 12, 12, 12, 0));
        }
    }

    private void openAppSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (RuntimeException ignored) {
        }
    }

    // ------------------------------------------------------------------ Contacts tab

    private View buildContacts() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundColor(Ui.WHITE);
        head.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 10));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.bold(this, "Contacts", 26, Ui.DARK);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button add = Ui.button(this, "＋ New", Ui.BLUE, Ui.WHITE);
        add.setOnClickListener(v -> startActivity(new Intent(this, EditActivity.class)));
        titleRow.addView(add, new LinearLayout.LayoutParams(-2, Ui.dp(this, 44)));
        head.addView(titleRow);

        search = Ui.input(this, "🔍  Search name or number", InputType.TYPE_CLASS_TEXT);
        search.setBackground(Ui.round(Ui.BG, Ui.dp(this, 24)));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                showContacts();
            }
        });
        head.addView(search, Ui.margins(this, -1, -2, 0, 12, 0, 8));

        LinearLayout filters = new LinearLayout(this);
        String[] f = {"All", "In Gmail", "Not in Gmail"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            Button b = Ui.button(this, f[i], Ui.LIGHT, Ui.DARK);
            b.setTextSize(14);
            b.setOnClickListener(v -> {
                filter = k;
                paintFilters();
                showContacts();
            });
            filterButtons[i] = b;
            filters.addView(b, Ui.margins(this, -2, Ui.dp(this, 38), 0, 0, 8, 0));
        }
        head.addView(filters);
        paintFilters();
        contactsInfo = Ui.text(this, "", 14, Ui.GREY);
        contactsInfo.setPadding(0, Ui.dp(this, 8), 0, 0);
        head.addView(contactsInfo);
        page.addView(head);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setBackgroundColor(Ui.WHITE);
        list.setFastScrollEnabled(true);
        list.setAdapter(contactsAdapter);
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        return page;
    }

    private void paintFilters() {
        for (int i = 0; i < 3; i++) {
            if (filterButtons[i] == null) continue;
            boolean on = i == filter;
            filterButtons[i].setBackground(Ui.ripple(on ? Ui.BLUE : Ui.LIGHT, Ui.dp(this, 19)));
            filterButtons[i].setTextColor(on ? Ui.WHITE : Ui.DARK);
        }
    }

    private boolean onlyWithNumbers() {
        return prefs.getBoolean("only_numbers", true);
    }

    private void loadContacts() {
        boolean only = onlyWithNumbers();
        io.execute(() -> {
            List<Store.Item> l = Store.list(this, only);
            main.post(() -> {
                contacts = l;
                showContacts();
            });
        });
    }

    private void showContacts() {
        String q = search.getText().toString().trim();
        List<Store.Item> shown = new ArrayList<>();
        int notInGmail = 0;
        for (Store.Item it : contacts) {
            if (!it.inGmail) notInGmail++;
            if (filter == 1 && !it.inGmail) continue;
            if (filter == 2 && it.inGmail) continue;
            if (Store.matches(it, q)) shown.add(it);
        }
        List<Object> rows = Rows.withHeaders(shown, q.isEmpty());
        if (rows.isEmpty()) {
            rows.add(Store.canRead(this)
                    ? (q.isEmpty() ? (filter == 2 ? "Every contact is saved in Gmail 👍" : "No contacts yet. Tap ＋ New to add one.")
                    : "No contact matches \"" + q + "\"")
                    : "Allow contacts permission to see the contacts.");
        }
        contactsAdapter.set(rows);
        String info = contacts.size() + " contacts";
        if (notInGmail > 0) info += "  ·  " + notInGmail + " not in Gmail";
        contactsInfo.setText(info);
    }

    private View bindContactRow(Object o) {
        if (o instanceof String) return Rows.empty(this, (String) o);
        if (o instanceof Rows.Header) return Rows.header(this, (Rows.Header) o);
        return Rows.contact(this, (Store.Item) o, it -> Act.openContact(this, it.id), this::contactMenu,
                it -> Act.call(this, it.number));
    }

    /** Long press on a contact. */
    private void contactMenu(Store.Item it) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!it.number.isEmpty()) {
            labels.add("📞  Call");
            actions.add(() -> Act.call(this, it.number));
            labels.add("✉️  Send SMS");
            actions.add(() -> Act.sms(this, it.number));
            labels.add("💬  WhatsApp");
            actions.add(() -> io.execute(() -> {
                Store.Detail d = Store.detail(this, it.id);
                main.post(() -> Act.whatsapp(this, d == null ? null : d.wa("profile"), it.number));
            }));
        }
        labels.add(it.starred ? "☆  Remove from favourites" : "⭐  Add to favourites");
        actions.add(() -> io.execute(() -> Store.setStarred(this, it.id, !it.starred)));
        labels.add("✏️  Edit");
        actions.add(() -> startActivity(new Intent(this, EditActivity.class).putExtra(EditActivity.EXTRA_ID, it.id)));
        if (!it.inGmail && it.hasPhoneCopy) {
            labels.add("☁️  Save in Gmail");
            actions.add(() -> moveOne(it));
        }
        labels.add("🗑  Delete");
        actions.add(() -> confirmDelete(it.id, it.name));
        new AlertDialog.Builder(this)
                .setTitle(it.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    private void moveOne(Store.Item it) {
        Account acc = Accounts.main(this);
        if (acc == null) {
            noGmailDialog();
            return;
        }
        io.execute(() -> {
            boolean ok = Store.moveToGmail(this, it.id, acc);
            if (ok) Accounts.syncNow(acc);
            main.post(() -> Act.toast(this, ok ? it.name + " saved in Gmail" : "Could not save in Gmail"));
        });
    }

    private void confirmDelete(long id, String name) {
        new AlertDialog.Builder(this)
                .setTitle("Delete " + name + "?")
                .setMessage("The contact is removed from this phone and from Gmail.")
                .setPositiveButton("Delete", (d, w) -> io.execute(() -> {
                    boolean ok = Store.delete(this, id);
                    main.post(() -> Act.toast(this, ok ? "Deleted" : "Could not delete"));
                }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void noGmailDialog() {
        new AlertDialog.Builder(this)
                .setTitle("No Gmail account")
                .setMessage("This phone has no Google (Gmail) account yet. Add Baba's Gmail account so contacts are backed up.")
                .setPositiveButton("Add Gmail account", (d, w) -> addGoogleAccount())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void addGoogleAccount() {
        try {
            Intent i = new Intent(Settings.ACTION_ADD_ACCOUNT);
            i.putExtra(Settings.EXTRA_ACCOUNT_TYPES, new String[]{Accounts.GOOGLE});
            startActivity(i);
        } catch (RuntimeException e) {
            try {
                startActivity(new Intent(Settings.ACTION_SYNC_SETTINGS));
            } catch (RuntimeException ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ Favourites tab

    private View buildFavourites() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(pageTitle("Favourites", "⭐ contacts and the people Baba calls most"));
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setBackgroundColor(Ui.WHITE);
        list.setAdapter(favAdapter);
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        return page;
    }

    private void loadFavourites() {
        io.execute(() -> {
            List<Object> rows = new ArrayList<>();
            List<Store.Item> all = contacts.isEmpty() ? Store.list(this, false) : contacts;
            List<Long> starredIds = new ArrayList<>();
            for (Store.Item it : all) {
                if (it.starred) {
                    rows.add(it);
                    starredIds.add(it.id);
                }
            }
            if (rows.isEmpty()) rows.add("No favourites yet.\nOpen a contact and tap ☆ to add one.");
            List<History.Call> most = History.mostCalled(this, 8);
            boolean head = false;
            for (History.Call c : most) {
                if (starredIds.contains(c.contactId)) continue;
                Store.Item found = null;
                for (Store.Item it : all) if (it.id == c.contactId) found = it;
                if (found == null) continue;
                if (!head) {
                    rows.add(new Rows.Header("MOST CALLED"));
                    head = true;
                }
                rows.add(found);
            }
            main.post(() -> favAdapter.set(rows));
        });
    }

    private View bindFavRow(Object o) {
        return bindContactRow(o);
    }

    // ------------------------------------------------------------------ History tab

    private View buildHistory() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = pageTitle("Call history", null);
        LinearLayout row = new LinearLayout(this);
        allBtn = Ui.button(this, "All calls", Ui.BLUE, Ui.WHITE);
        missedBtn = Ui.button(this, "Missed", Ui.LIGHT, Ui.DARK);
        allBtn.setOnClickListener(v -> {
            missedOnly = false;
            loadHistory();
        });
        missedBtn.setOnClickListener(v -> {
            missedOnly = true;
            loadHistory();
        });
        row.addView(allBtn, Ui.margins(this, -2, Ui.dp(this, 40), 0, 8, 8, 0));
        row.addView(missedBtn, Ui.margins(this, -2, Ui.dp(this, 40), 0, 8, 0, 0));
        head.addView(row);
        page.addView(head);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setBackgroundColor(Ui.WHITE);
        list.setAdapter(historyAdapter);
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        return page;
    }

    private void loadHistory() {
        allBtn.setBackground(Ui.ripple(missedOnly ? Ui.LIGHT : Ui.BLUE, Ui.dp(this, 20)));
        allBtn.setTextColor(missedOnly ? Ui.DARK : Ui.WHITE);
        missedBtn.setBackground(Ui.ripple(missedOnly ? Ui.RED : Ui.LIGHT, Ui.dp(this, 20)));
        missedBtn.setTextColor(missedOnly ? Ui.WHITE : Ui.DARK);
        boolean m = missedOnly;
        io.execute(() -> {
            List<Object> rows = new ArrayList<>(History.recent(this, 300, m));
            if (rows.isEmpty()) rows.add(History.canReadCalls(this) ? "No calls" : "Allow call history permission to see calls.");
            main.post(() -> historyAdapter.set(rows));
        });
    }

    private View callRow(History.Call c) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        row.setBackground(Ui.ripple(Ui.WHITE, 0));
        String who = c.name != null ? c.name : Num.pretty(c.number);
        TextView av = Ui.avatar(this, c.name != null ? c.name : "#", false, 46);
        row.addView(av);
        if (c.contactId >= 0) Photos.bind(this, av, c.contactId, false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 6), 0);
        TextView name = Ui.bold(this, who + (c.times > 1 ? "  (" + c.times + ")" : ""), 18,
                c.type == CallLog.Calls.MISSED_TYPE ? Ui.RED : Ui.DARK);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(name);
        String sub = History.label(c.type) + "  ·  " + Ui.full(c.date)
                + (c.duration > 0 ? "  ·  " + Ui.duration(c.duration) : "");
        col.addView(Ui.text(this, sub, 14, History.color(c.type)));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        TextView btn = Ui.text(this, "📞", 22, Ui.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.ripple(Ui.GREEN_BG, Ui.dp(this, 26)));
        int s = Ui.dp(this, 52);
        btn.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        btn.setOnClickListener(v -> Act.call(this, c.number));
        row.addView(btn);
        row.setOnClickListener(v -> {
            if (c.contactId >= 0) Act.openContact(this, c.contactId);
            else unknownNumber(c.number);
        });
        return row;
    }

    private void unknownNumber(String number) {
        if (number == null || number.isEmpty()) return;
        String[] items = {"📞  Call", "✉️  Send SMS", "💬  WhatsApp", "➕  Save as new contact", "📋  Copy number"};
        new AlertDialog.Builder(this)
                .setTitle(Num.pretty(number))
                .setItems(items, (d, w) -> {
                    if (w == 0) Act.call(this, number);
                    else if (w == 1) Act.sms(this, number);
                    else if (w == 2) Act.whatsapp(this, null, number);
                    else if (w == 3) Act.addContact(this, number);
                    else Act.copy(this, "Number", number);
                })
                .show();
    }

    // ------------------------------------------------------------------ WhatsApp tab

    private View buildWhatsApp() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(pageTitle("WhatsApp messages", "Saved on this phone from WhatsApp notifications"));
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setBackgroundColor(Ui.WHITE);
        list.setAdapter(waAdapter);
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        return page;
    }

    private void loadWhatsApp() {
        io.execute(() -> {
            List<WaDb.Chat> chats = WaDb.get(this).chats();
            boolean on = WaDb.listening(this);
            main.post(() -> {
                List<Object> rows = new ArrayList<>();
                if (!on) rows.add(waSetupCard());
                rows.addAll(chats);
                if (chats.isEmpty() && on) {
                    rows.add(Rows.empty(this, "No WhatsApp messages saved yet.\nNew messages will appear here as they arrive."));
                }
                waAdapter.set(rows);
            });
        });
    }

    private View waSetupCard() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 4));
        LinearLayout card = Ui.card(this, Ui.GREEN_BG);
        card.addView(Ui.bold(this, "Turn on WhatsApp messages", 18, Ui.DARK));
        card.addView(Ui.text(this, "WhatsApp does not let any other app read its chats. Private Contacts can save "
                + "each new message from WhatsApp's notification, so every contact's page shows what they wrote.\n\n"
                + "Only new messages from now on are saved. Everything stays on this phone.", 15, Ui.GREY));
        Button b = Ui.button(this, "Turn on (Notification access)", Ui.WA_GREEN, Ui.WHITE);
        b.setOnClickListener(v -> openListenerSettings());
        card.addView(b, Ui.margins(this, -2, Ui.dp(this, 46), 0, 12, 0, 0));
        wrap.addView(card, new LinearLayout.LayoutParams(-1, -2));
        return wrap;
    }

    private void openListenerSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
            i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    new ComponentName(this, WaListener.class).flattenToString());
            startActivity(i);
        } catch (RuntimeException e) {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (RuntimeException ignored) {
                Act.toast(this, "Open Settings → Notifications → Notification access");
            }
        }
    }

    private View chatRow(WaDb.Chat ch) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        row.setBackground(Ui.ripple(Ui.WHITE, 0));
        row.addView(Ui.avatar(this, ch.group ? "👥" : ch.chat, false, 48));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 14), 0, 0, 0);
        LinearLayout top = new LinearLayout(this);
        TextView name = Ui.bold(this, ch.chat, 18, Ui.DARK);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(Ui.text(this, Ui.when(ch.time), 13, Ui.GREY));
        col.addView(top);
        TextView last = Ui.text(this, ch.last == null ? "" : ch.last, 15, Ui.GREY);
        last.setSingleLine(true);
        last.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(last);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        row.setOnClickListener(v -> startActivity(new Intent(this, WaChatActivity.class)
                .putExtra(WaChatActivity.EXTRA_CHAT, ch.chat)));
        return row;
    }

    // ------------------------------------------------------------------ Gmail tab

    private View buildGmail() {
        ScrollView sv = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(pageTitle("Gmail & settings", "Contacts are kept safe in Baba's Gmail account"));
        gmailBody = new LinearLayout(this);
        gmailBody.setOrientation(LinearLayout.VERTICAL);
        gmailBody.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 24));
        page.addView(gmailBody);
        sv.addView(page);
        return sv;
    }

    private void loadGmail() {
        io.execute(() -> {
            List<Account> accounts = Accounts.google(this);
            Account mainAcc = Accounts.main(this);
            Account saveTo = Accounts.saveTo(this);
            boolean master = Accounts.masterSyncOn();
            boolean sync = mainAcc != null && Accounts.contactSyncOn(mainAcc);
            boolean syncing = mainAcc != null && Accounts.syncing(mainAcc);
            List<Store.Item> all = Store.list(this, false);
            int inGmail = 0, movable = 0;
            for (Store.Item it : all) {
                if (it.inGmail) inGmail++;
                else if (it.hasPhoneCopy) movable++;
            }
            int waCount = WaDb.get(this).count();
            boolean waOn = WaDb.listening(this);
            final int fIn = inGmail, fMove = movable;
            main.post(() -> paintGmail(accounts, mainAcc, saveTo, master, sync, syncing, all, fIn, fMove, waCount, waOn));
        });
    }

    private void paintGmail(List<Account> accounts, Account acc, Account saveTo, boolean master, boolean sync,
                            boolean syncing, List<Store.Item> all, int inGmail, int movable, int waCount, boolean waOn) {
        gmailBody.removeAllViews();

        // --- account + sync
        LinearLayout card = Ui.card(this, Ui.WHITE);
        if (acc == null) {
            card.addView(Ui.bold(this, "⚠️ No Gmail account on this phone", 18, Ui.RED));
            card.addView(Ui.text(this, "Add Baba's Gmail account so all contacts are backed up and come back on a new phone.",
                    15, Ui.GREY));
            Button add = Ui.button(this, "Add Gmail account", Ui.BLUE, Ui.WHITE);
            add.setOnClickListener(v -> addGoogleAccount());
            card.addView(add, Ui.margins(this, -2, Ui.dp(this, 46), 0, 12, 0, 0));
        } else {
            card.addView(Ui.text(this, "Gmail account", 14, Ui.GREY));
            card.addView(Ui.bold(this, acc.name, 19, Ui.DARK));
            boolean ok = master && sync;
            TextView status = Ui.bold(this, ok ? (syncing ? "🔄 Syncing now…" : "✅ Contact sync is ON — new contacts are backed up")
                    : "⚠️ Contact sync is OFF — contacts are NOT backed up", 16, ok ? Ui.GREEN : Ui.RED);
            status.setPadding(0, Ui.dp(this, 8), 0, 0);
            card.addView(status);
            LinearLayout btns = new LinearLayout(this);
            if (!ok) {
                Button on = Ui.button(this, "Turn sync on", Ui.GREEN, Ui.WHITE);
                on.setOnClickListener(v -> {
                    boolean done = Accounts.turnSyncOn(acc);
                    if (!done) {
                        try {
                            startActivity(new Intent(Settings.ACTION_SYNC_SETTINGS));
                        } catch (RuntimeException ignored) {
                        }
                    } else Accounts.syncNow(acc);
                    main.postDelayed(this::loadGmail, 800);
                });
                btns.addView(on, Ui.margins(this, -2, Ui.dp(this, 44), 0, 0, 8, 0));
            }
            Button now = Ui.button(this, "🔄 Sync now", Ui.BLUE, Ui.WHITE);
            now.setOnClickListener(v -> {
                Act.toast(this, Accounts.syncNow(acc) ? "Syncing with Gmail…" : "Could not start sync");
                main.postDelayed(this::loadGmail, 1500);
            });
            btns.addView(now, new LinearLayout.LayoutParams(-2, Ui.dp(this, 44)));
            card.addView(btns, Ui.margins(this, -1, -2, 0, 12, 0, 0));
        }
        gmailBody.addView(card, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // --- counts + move
        LinearLayout counts = Ui.card(this, movable > 0 ? Ui.YELLOW_BG : Ui.GREEN_BG);
        counts.addView(Ui.bold(this, all.size() + " contacts on this phone", 18, Ui.DARK));
        counts.addView(Ui.text(this, "☁️ " + inGmail + " saved in Gmail", 16, Ui.GREEN));
        if (movable > 0) {
            counts.addView(Ui.text(this, "📱 " + movable + " only on this phone (not backed up)", 16, Ui.ORANGE));
            Button move = Ui.button(this, "Save all " + movable + " in Gmail", Ui.ORANGE, Ui.WHITE);
            move.setOnClickListener(v -> moveAll(acc, all, movable));
            counts.addView(move, Ui.margins(this, -2, Ui.dp(this, 46), 0, 12, 0, 0));
        } else if (!all.isEmpty()) {
            counts.addView(Ui.text(this, "Every contact is backed up 👍", 15, Ui.GREY));
        }
        gmailBody.addView(counts, Ui.margins(this, -1, -2, 0, 12, 0, 0));

        // --- where new contacts go
        gmailBody.addView(Ui.section(this, "SAVE NEW CONTACTS IN"));
        LinearLayout where = Ui.card(this, Ui.WHITE);
        List<String> names = new ArrayList<>();
        for (Account a : accounts) names.add("Gmail: " + a.name);
        names.add("This phone only (not backed up)");
        String current = saveTo == null ? names.get(names.size() - 1) : "Gmail: " + saveTo.name;
        where.addView(Ui.bold(this, current, 17, saveTo == null ? Ui.ORANGE : Ui.DARK));
        Button change = Ui.button(this, "Change", Ui.LIGHT, Ui.DARK);
        change.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Save new contacts in")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    Accounts.setSaveTo(this, w < accounts.size() ? accounts.get(w).name : Accounts.PHONE_ONLY);
                    loadGmail();
                }).show());
        where.addView(change, Ui.margins(this, -2, Ui.dp(this, 40), 0, 10, 0, 0));
        gmailBody.addView(where);

        // --- WhatsApp
        gmailBody.addView(Ui.section(this, "WHATSAPP MESSAGES"));
        LinearLayout wa = Ui.card(this, Ui.WHITE);
        wa.addView(Ui.bold(this, waOn ? "✅ Saving new WhatsApp messages" : "Off — WhatsApp messages are not saved",
                16, waOn ? Ui.GREEN : Ui.GREY));
        wa.addView(Ui.text(this, waCount + " messages saved on this phone", 15, Ui.GREY));
        LinearLayout waBtns = new LinearLayout(this);
        Button waSet = Ui.button(this, waOn ? "Notification access" : "Turn on", waOn ? Ui.LIGHT : Ui.WA_GREEN,
                waOn ? Ui.DARK : Ui.WHITE);
        waSet.setOnClickListener(v -> openListenerSettings());
        waBtns.addView(waSet, Ui.margins(this, -2, Ui.dp(this, 42), 0, 0, 8, 0));
        if (waCount > 0) {
            Button clear = Ui.button(this, "Delete saved", Ui.LIGHT, Ui.RED);
            clear.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Delete all saved WhatsApp messages?")
                    .setMessage("Only the copies in Private Contacts are deleted. WhatsApp itself is not touched.")
                    .setPositiveButton("Delete", (d, w) -> io.execute(() -> {
                        WaDb.get(this).clear();
                        main.post(this::loadGmail);
                    }))
                    .setNegativeButton("Cancel", null).show());
            waBtns.addView(clear, new LinearLayout.LayoutParams(-2, Ui.dp(this, 42)));
        }
        wa.addView(waBtns, Ui.margins(this, -1, -2, 0, 10, 0, 0));
        gmailBody.addView(wa);

        // --- tools
        gmailBody.addView(Ui.section(this, "TOOLS"));
        LinearLayout tools = Ui.card(this, Ui.WHITE);
        Switch only = new Switch(this);
        only.setText("Hide contacts without a phone number");
        only.setTextSize(16);
        only.setTextColor(Ui.DARK);
        only.setChecked(onlyWithNumbers());
        only.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean("only_numbers", on).apply();
            loadContacts();
        });
        tools.addView(only, Ui.margins(this, -1, Ui.dp(this, 48), 0, 0, 0, 0));
        Button dup = Ui.button(this, "🔗 Find & join duplicate contacts", Ui.LIGHT, Ui.DARK);
        dup.setOnClickListener(v -> findDuplicates());
        tools.addView(dup, Ui.margins(this, -1, Ui.dp(this, 46), 0, 8, 0, 0));
        Button backup = Ui.button(this, "💾 Save a backup file (.vcf)", Ui.LIGHT, Ui.DARK);
        backup.setOnClickListener(v -> startExport());
        tools.addView(backup, Ui.margins(this, -1, Ui.dp(this, 46), 0, 8, 0, 0));
        Button accts = Ui.button(this, "⚙️ Phone's account & sync settings", Ui.LIGHT, Ui.DARK);
        accts.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_SYNC_SETTINGS));
            } catch (RuntimeException ignored) {
            }
        });
        tools.addView(accts, Ui.margins(this, -1, Ui.dp(this, 46), 0, 8, 0, 0));
        gmailBody.addView(tools);

        TextView note = Ui.text(this, "Private Contacts has no internet permission. The phone's own Google sync "
                + "uploads the contacts to Gmail, so they also appear at contacts.google.com and on any new phone "
                + "signed in with the same Gmail.", 13, Ui.GREY);
        note.setPadding(Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6), 0);
        gmailBody.addView(note);
    }

    private void moveAll(Account acc, List<Store.Item> all, int count) {
        if (acc == null) {
            noGmailDialog();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Save " + count + " contacts in Gmail?")
                .setMessage("They are copied into " + acc.name + " with all their numbers, emails and photos, "
                        + "then the phone-only copy is removed. Nothing is lost.")
                .setPositiveButton("Save in Gmail", (d, w) -> {
                    Act.toast(this, "Saving in Gmail…");
                    io.execute(() -> {
                        int ok = 0, fail = 0;
                        for (Store.Item it : all) {
                            if (it.inGmail || !it.hasPhoneCopy) continue;
                            if (Store.moveToGmail(this, it.id, acc)) ok++;
                            else fail++;
                        }
                        Accounts.syncNow(acc);
                        final int o = ok, f = fail;
                        main.post(() -> {
                            new AlertDialog.Builder(this)
                                    .setTitle("Done")
                                    .setMessage(o + " contacts saved in Gmail." + (f > 0 ? "\n" + f + " could not be moved." : ""))
                                    .setPositiveButton("OK", null).show();
                            reloadAll();
                        });
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void findDuplicates() {
        Act.toast(this, "Looking for duplicates…");
        io.execute(() -> {
            List<List<Store.Item>> groups = Store.duplicates(this);
            main.post(() -> showDuplicates(groups));
        });
    }

    private void showDuplicates(List<List<Store.Item>> groups) {
        if (groups.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("No duplicates").setMessage("No two contacts share a number or name 👍")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String[] labels = new String[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            StringBuilder b = new StringBuilder();
            for (Store.Item it : groups.get(i)) {
                if (b.length() > 0) b.append("  +  ");
                b.append(it.name);
            }
            labels[i] = b.toString();
        }
        new AlertDialog.Builder(this)
                .setTitle(groups.size() + " possible duplicates — tap to join")
                .setItems(labels, (d, w) -> joinGroup(groups.get(w)))
                .setNegativeButton("Close", null)
                .show();
    }

    private void joinGroup(List<Store.Item> g) {
        StringBuilder msg = new StringBuilder("These will become one contact:\n");
        for (Store.Item it : g) msg.append("\n• ").append(it.name).append("  ").append(Num.pretty(it.number));
        new AlertDialog.Builder(this)
                .setTitle("Join contacts?")
                .setMessage(msg.toString())
                .setPositiveButton("Join", (d, w) -> io.execute(() -> {
                    List<Long> ids = new ArrayList<>();
                    for (Store.Item it : g) ids.add(it.id);
                    boolean ok = Store.join(this, ids);
                    main.post(() -> {
                        Act.toast(this, ok ? "Joined" : "Could not join");
                        reloadAll();
                    });
                }))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startExport() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/x-vcard");
        i.putExtra(Intent.EXTRA_TITLE, "Contacts-backup-" + new java.text.SimpleDateFormat("yyyy-MM-dd",
                java.util.Locale.ENGLISH).format(new java.util.Date()) + ".vcf");
        try {
            startActivityForResult(i, REQ_EXPORT);
        } catch (RuntimeException e) {
            Act.toast(this, "Could not open the file saver");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_EXPORT || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri dest = data.getData();
        Act.toast(this, "Saving backup…");
        io.execute(() -> {
            List<Store.Item> all = Store.list(this, false);
            boolean ok = false;
            try (InputStream in = getContentResolver().openInputStream(Store.vcards(all));
                 OutputStream out = getContentResolver().openOutputStream(dest)) {
                if (in != null && out != null) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    ok = true;
                }
            } catch (Exception ignored) {
            }
            final boolean done = ok;
            main.post(() -> Act.toast(this, done ? "Backup saved: " + all.size() + " contacts" : "Could not save the backup"));
        });
    }

    // ------------------------------------------------------------------ helpers

    private LinearLayout pageTitle(String title, String sub) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setBackgroundColor(Ui.WHITE);
        head.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 12));
        head.addView(Ui.bold(this, title, 26, Ui.DARK));
        if (sub != null) head.addView(Ui.text(this, sub, 14, Ui.GREY));
        return head;
    }
}
