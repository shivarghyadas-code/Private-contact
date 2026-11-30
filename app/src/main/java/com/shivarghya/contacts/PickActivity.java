package com.shivarghya.contacts;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** "Choose a contact" (or one of their numbers) for another app or for "Add to existing contact". */
public class PickActivity extends Activity {

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Ui.RowAdapter adapter = new Ui.RowAdapter(this::bind);
    private List<Store.Item> all = new ArrayList<>();
    private EditText search;
    private boolean phoneMode;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Ui.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        String type = getIntent().getType();
        if (type == null && getIntent().getData() != null) type = getContentResolver().getType(getIntent().getData());
        phoneMode = type != null && type.contains("phone");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.WHITE);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 12), 0);
        Button back = Ui.button(this, "✕", Ui.WHITE, Ui.DARK);
        back.setTextSize(22);
        back.setOnClickListener(v -> {
            setResult(RESULT_CANCELED);
            finish();
        });
        bar.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 48)));
        bar.addView(Ui.bold(this, phoneMode ? "Choose a number" : "Choose a contact", 21, Ui.DARK));
        root.addView(bar);
        search = Ui.input(this, "🔍  Search name or number", InputType.TYPE_CLASS_TEXT);
        search.setBackground(Ui.round(Ui.BG, Ui.dp(this, 24)));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                show();
            }
        });
        root.addView(search, Ui.margins(this, -1, -2, 14, 8, 14, 8));
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setFastScrollEnabled(true);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        if (!Store.canRead(this)) {
            Act.toast(this, "Open Private Contacts once and allow contacts permission");
            finish();
            return;
        }
        io.execute(() -> {
            List<Store.Item> l = Store.list(this, phoneMode);
            main.post(() -> {
                all = l;
                show();
            });
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    private void show() {
        String q = search.getText().toString().trim();
        List<Store.Item> shown = new ArrayList<>();
        for (Store.Item it : all) if (Store.matches(it, q)) shown.add(it);
        List<Object> rows = Rows.withHeaders(shown, q.isEmpty());
        if (rows.isEmpty()) rows.add("No contacts found");
        adapter.set(rows);
    }

    private View bind(Object o) {
        if (o instanceof String) return Rows.empty(this, (String) o);
        if (o instanceof Rows.Header) return Rows.header(this, (Rows.Header) o);
        return Rows.contact(this, (Store.Item) o, this::picked, null, null);
    }

    private void picked(Store.Item it) {
        if (!phoneMode) {
            finishWith(it.uri());
            return;
        }
        io.execute(() -> {
            List<long[]> ids = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            try (Cursor cur = getContentResolver().query(Phone.CONTENT_URI, new String[]{Phone._ID, Phone.NUMBER,
                    Phone.TYPE, Phone.LABEL}, Phone.CONTACT_ID + "=?", new String[]{String.valueOf(it.id)}, null)) {
                List<String> seen = new ArrayList<>();
                while (cur != null && cur.moveToNext()) {
                    String n = cur.getString(1);
                    if (n == null || seen.contains(Num.key(n))) continue;
                    seen.add(Num.key(n));
                    ids.add(new long[]{cur.getLong(0)});
                    labels.add(Num.pretty(n) + "   (" + Phone.getTypeLabel(getResources(), cur.getInt(2), cur.getString(3)) + ")");
                }
            } catch (RuntimeException ignored) {
            }
            main.post(() -> {
                if (ids.isEmpty()) return;
                if (ids.size() == 1) {
                    finishWith(ContentUris.withAppendedId(Phone.CONTENT_URI, ids.get(0)[0]));
                    return;
                }
                new AlertDialog.Builder(this).setTitle(it.name)
                        .setItems(labels.toArray(new String[0]), (d, w) ->
                                finishWith(ContentUris.withAppendedId(Phone.CONTENT_URI, ids.get(w)[0])))
                        .show();
            });
        });
    }

    private void finishWith(Uri u) {
        Intent r = new Intent().setData(u);
        r.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        setResult(RESULT_OK, r);
        finish();
    }
}
