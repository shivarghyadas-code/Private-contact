package com.shivarghya.contacts;

import android.app.Activity;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** List rows shared by the home screen and the "choose a contact" screen. */
final class Rows {
    private Rows() {}

    /** A letter heading in the contact list ("A", "B" …). */
    static final class Header {
        final String letter;

        Header(String l) {
            letter = l;
        }
    }

    /** Puts letter headings between contacts (only when not searching). */
    static List<Object> withHeaders(List<Store.Item> items, boolean headers) {
        List<Object> out = new ArrayList<>();
        String last = null;
        for (Store.Item it : items) {
            if (headers) {
                String l = Ui.initial(it.name).toUpperCase(Locale.ROOT);
                if (!l.equals(last)) {
                    out.add(new Header(l));
                    last = l;
                }
            }
            out.add(it);
        }
        return out;
    }

    static View header(Activity a, Header h) {
        TextView t = Ui.bold(a, h.letter, 15, Ui.BLUE);
        t.setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 4));
        return t;
    }

    interface OnItem {
        void on(Store.Item it);
    }

    /** Photo, name, number, Gmail tag, and a green call button. */
    static View contact(Activity a, Store.Item it, OnItem tap, OnItem longTap, OnItem call) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(a, 12);
        row.setPadding(Ui.dp(a, 16), p, Ui.dp(a, 10), p);
        row.setBackground(Ui.ripple(Ui.WHITE, 0));
        row.setMinimumHeight(Ui.dp(a, 72));

        TextView av = Ui.avatar(a, it.name, false, 50);
        row.addView(av);
        if (it.hasPhoto) Photos.bind(a, av, it.id, false);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 6), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        col.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = Ui.bold(a, it.name, 19, Ui.DARK);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (it.starred) top.addView(Ui.text(a, " ⭐", 15, Ui.ORANGE));
        col.addView(top);

        LinearLayout sub = new LinearLayout(a);
        sub.setGravity(Gravity.CENTER_VERTICAL);
        String line = it.number.isEmpty() ? "No phone number" : Num.pretty(it.number)
                + (it.numbers > 1 ? "  +" + (it.numbers - 1) : "");
        TextView num = Ui.text(a, line, 15, Ui.GREY);
        num.setSingleLine(true);
        sub.addView(num);
        if (!it.inGmail) {
            TextView tag = Ui.tag(a, it.hasPhoneCopy ? "Not in Gmail" : "App only", Ui.ORANGE, Ui.YELLOW_BG);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = Ui.dp(a, 8);
            sub.addView(tag, tl);
        }
        col.addView(sub);
        row.addView(col);

        if (call != null && !it.number.isEmpty()) {
            TextView btn = Ui.text(a, "📞", 22, Ui.WHITE);
            btn.setGravity(Gravity.CENTER);
            btn.setBackground(Ui.ripple(Ui.GREEN_BG, Ui.dp(a, 26)));
            int s = Ui.dp(a, 52);
            btn.setLayoutParams(new LinearLayout.LayoutParams(s, s));
            btn.setOnClickListener(v -> call.on(it));
            row.addView(btn);
        }
        row.setOnClickListener(v -> tap.on(it));
        if (longTap != null) row.setOnLongClickListener(v -> {
            longTap.on(it);
            return true;
        });
        return row;
    }

    /** "No contacts" / "Nothing found" message inside a list. */
    static TextView empty(Activity a, String s) {
        TextView t = Ui.text(a, s, 17, Ui.GREY);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(a, 24), Ui.dp(a, 48), Ui.dp(a, 24), Ui.dp(a, 24));
        return t;
    }
}
