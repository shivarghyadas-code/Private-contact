package com.shivarghya.contacts;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Saved WhatsApp messages of one chat, oldest at the top like WhatsApp. */
public class WaChatActivity extends Activity {

    static final String EXTRA_CHAT = "chat";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Ui.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        String chat = getIntent().getStringExtra(EXTRA_CHAT);
        if (chat == null) {
            finish();
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFECE5DD);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.WHITE);
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        Button back = Ui.button(this, "←", Ui.WHITE, Ui.DARK);
        back.setTextSize(24);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 48)));
        TextView title = Ui.bold(this, chat, 20, Ui.DARK);
        title.setSingleLine(true);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        io.execute(() -> {
            long[] contact = Store.idFor(this, chat);
            if (contact == null) contact = findByName(chat);
            long[] found = contact;
            main.post(() -> {
                if (found == null || isFinishing()) return;
                Button open = Ui.button(this, "Contact", Ui.LIGHT, Ui.BLUE);
                open.setOnClickListener(v -> Act.openContact(this, found[0]));
                bar.addView(open, new LinearLayout.LayoutParams(-2, Ui.dp(this, 42)));
            });
        });
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 24));
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView note = Ui.text(this, "Only messages that arrived as notifications are saved here. Long-press a message to copy it.",
                12, Ui.GREY);
        note.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 8));
        note.setBackgroundColor(Ui.WHITE);
        root.addView(note);
        setContentView(root);

        io.execute(() -> {
            List<WaDb.Msg> msgs = WaDb.get(this).messages(chat, 1000);
            Collections.reverse(msgs);
            main.post(() -> {
                String lastDay = null;
                for (WaDb.Msg m : msgs) {
                    String day = Ui.when(m.time).contains(":") ? "Today" : Ui.when(m.time);
                    if (!day.equals(lastDay)) {
                        TextView d = Ui.bold(this, day, 13, Ui.GREY);
                        d.setGravity(Gravity.CENTER);
                        d.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
                        list.addView(d);
                        lastDay = day;
                    }
                    list.addView(bubble(m));
                }
                sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
            });
        });
    }

    private long[] findByName(String name) {
        for (Store.Item it : Store.list(this, false)) if (it.name.equals(name)) return new long[]{it.id};
        return null;
    }

    private View bubble(WaDb.Msg m) {
        boolean mine = "You".equals(m.sender);
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackground(Ui.round(mine ? 0xFFDCF8C6 : Ui.WHITE, Ui.dp(this, 12)));
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        if (m.group && !mine) b.addView(Ui.bold(this, m.sender, 13, Ui.WA_GREEN));
        b.addView(Ui.text(this, m.text, 17, Ui.DARK));
        TextView t = Ui.text(this, new java.text.SimpleDateFormat("h:mm a", java.util.Locale.ENGLISH)
                .format(new java.util.Date(m.time)), 11, Ui.GREY);
        t.setGravity(Gravity.END);
        b.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = Ui.dp(this, 5);
        lp.gravity = mine ? Gravity.END : Gravity.START;
        if (mine) lp.leftMargin = Ui.dp(this, 48);
        else lp.rightMargin = Ui.dp(this, 48);
        b.setLayoutParams(lp);
        b.setOnLongClickListener(v -> {
            Act.copy(this, "Message", m.text);
            return true;
        });
        return b;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }
}
