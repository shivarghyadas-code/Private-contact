package com.shivarghya.contacts;

import android.accounts.Account;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.CommonDataKinds.Note;
import android.provider.ContactsContract.CommonDataKinds.Organization;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Photo;
import android.provider.ContactsContract.CommonDataKinds.StructuredName;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.provider.ContactsContract.CommonDataKinds.Website;
import android.provider.ContactsContract.Data;
import android.provider.ContactsContract.Intents.Insert;
import android.provider.ContactsContract.RawContacts;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Add a new contact (saved in Gmail) or edit one. Also opens for "Add to contacts" from other apps. */
public class EditActivity extends Activity {

    static final String EXTRA_ID = "contact_id";
    private static final int REQ_PHOTO = 1, REQ_PICK_EXISTING = 2;

    private static final int[] PHONE_TYPES = {Phone.TYPE_MOBILE, Phone.TYPE_HOME, Phone.TYPE_WORK, Phone.TYPE_OTHER};
    private static final String[] PHONE_NAMES = {"Mobile", "Home", "Work", "Other"};
    private static final int[] EMAIL_TYPES = {Email.TYPE_HOME, Email.TYPE_WORK, Email.TYPE_OTHER};
    private static final String[] EMAIL_NAMES = {"Personal", "Work", "Other"};

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private long contactId = -1, rawId = -1;
    private String rawAccountLabel;
    private Account saveTo;
    private boolean saveToChosen;

    private TextView avatar, accountView;
    private EditText name, address, company, jobTitle, website, notes;
    private LinearLayout phonesBox, emailsBox;
    private Button birthdayBtn;
    private String birthday;                  // "yyyy-MM-dd" or "--MM-dd" or null
    private byte[] newPhoto;
    private boolean photoChanged, hadPhoto, saving;
    private final List<Row> phoneRows = new ArrayList<>(), emailRows = new ArrayList<>();

    /** One number / email line in the form. */
    private static final class Row {
        EditText value;
        Button typeBtn;
        int type;
        String custom;
        boolean primary;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Ui.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        if (!Store.canWrite(this)) {
            Act.toast(this, "Open Private Contacts once and allow contacts permission");
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        buildForm();
        Intent i = getIntent();
        contactId = i.getLongExtra(EXTRA_ID, -1);
        String action = i.getAction();
        if (contactId < 0 && Intent.ACTION_EDIT.equals(action) && i.getData() != null) {
            Uri u = i.getData();
            io.execute(() -> {
                long id = Store.resolve(this, u);
                main.post(() -> {
                    contactId = id;
                    loadExisting(false);
                });
            });
        } else if (contactId >= 0) {
            loadExisting(false);
        } else {
            setNew();
            prefillFromIntent(i);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    // ------------------------------------------------------------------ form

    private void buildForm() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.WHITE);
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        Button cancel = Ui.button(this, "✕", Ui.WHITE, Ui.DARK);
        cancel.setTextSize(22);
        cancel.setOnClickListener(v -> finish());
        bar.addView(cancel, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 48)));
        TextView title = Ui.bold(this, "Contact", 21, Ui.DARK);
        title.setTag("title");
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button save = Ui.button(this, "✔ Save", Ui.BLUE, Ui.WHITE);
        save.setOnClickListener(v -> save());
        bar.addView(save, new LinearLayout.LayoutParams(-2, Ui.dp(this, 46)));
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 40));

        // photo
        LinearLayout photoRow = new LinearLayout(this);
        photoRow.setGravity(Gravity.CENTER);
        avatar = Ui.avatar(this, "+", false, 96);
        avatar.setText("📷");
        avatar.setOnClickListener(v -> photoMenu());
        photoRow.addView(avatar);
        f.addView(photoRow);
        TextView photoHint = Ui.text(this, "Tap to add a photo", 13, Ui.GREY);
        photoHint.setGravity(Gravity.CENTER);
        f.addView(photoHint);

        // account
        accountView = Ui.bold(this, "", 15, Ui.GREEN);
        accountView.setBackground(Ui.ripple(Ui.GREEN_BG, Ui.dp(this, 12)));
        accountView.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        accountView.setOnClickListener(v -> chooseAccount());
        f.addView(accountView, Ui.margins(this, -1, -2, 0, 14, 0, 0));

        f.addView(Ui.section(this, "NAME"));
        name = Ui.input(this, "Full name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS
                | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        f.addView(name);

        f.addView(Ui.section(this, "PHONE NUMBERS"));
        phonesBox = new LinearLayout(this);
        phonesBox.setOrientation(LinearLayout.VERTICAL);
        f.addView(phonesBox);
        Button addPhone = Ui.button(this, "＋ Add another number", Ui.WHITE, Ui.BLUE);
        addPhone.setOnClickListener(v -> addPhoneRow(null, Phone.TYPE_MOBILE, null, false).value.requestFocus());
        f.addView(addPhone, Ui.margins(this, -2, Ui.dp(this, 42), 0, 8, 0, 0));

        f.addView(Ui.section(this, "EMAIL"));
        emailsBox = new LinearLayout(this);
        emailsBox.setOrientation(LinearLayout.VERTICAL);
        f.addView(emailsBox);
        Button addEmail = Ui.button(this, "＋ Add email", Ui.WHITE, Ui.BLUE);
        addEmail.setOnClickListener(v -> addEmailRow(null, Email.TYPE_HOME, null).value.requestFocus());
        f.addView(addEmail, Ui.margins(this, -2, Ui.dp(this, 42), 0, 8, 0, 0));

        f.addView(Ui.section(this, "ADDRESS"));
        address = Ui.input(this, "Address", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS);
        address.setMinLines(2);
        f.addView(address);

        f.addView(Ui.section(this, "WORK"));
        company = Ui.input(this, "Company / business", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        f.addView(company);
        jobTitle = Ui.input(this, "Job / work (driver, shop, garage …)", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        f.addView(jobTitle, Ui.margins(this, -1, -2, 0, 8, 0, 0));

        f.addView(Ui.section(this, "BIRTHDAY"));
        birthdayBtn = Ui.button(this, "🎂 Add birthday", Ui.WHITE, Ui.DARK);
        birthdayBtn.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        birthdayBtn.setOnClickListener(v -> chooseBirthday());
        f.addView(birthdayBtn, new LinearLayout.LayoutParams(-1, Ui.dp(this, 52)));

        f.addView(Ui.section(this, "WEBSITE"));
        website = Ui.input(this, "Website", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        f.addView(website);

        f.addView(Ui.section(this, "NOTES"));
        notes = Ui.input(this, "Notes (vehicle number, where you met …)", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        notes.setMinLines(2);
        f.addView(notes);

        sv.addView(f);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private void setTitle(String t) {
        View v = getWindow().getDecorView().findViewWithTag("title");
        if (v instanceof TextView) ((TextView) v).setText(t);
    }

    private Row addPhoneRow(String value, int type, String custom, boolean primary) {
        Row r = new Row();
        r.type = type;
        r.custom = custom;
        r.primary = primary;
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        r.value = Ui.input(this, "Phone number", InputType.TYPE_CLASS_PHONE);
        if (value != null) r.value.setText(value);
        line.addView(r.value, new LinearLayout.LayoutParams(0, -2, 1));
        r.typeBtn = Ui.button(this, typeName(r, PHONE_TYPES, PHONE_NAMES), Ui.LIGHT, Ui.DARK);
        r.typeBtn.setTextSize(14);
        r.typeBtn.setOnClickListener(v -> chooseType(r, PHONE_TYPES, PHONE_NAMES));
        line.addView(r.typeBtn, Ui.margins(this, -2, Ui.dp(this, 44), 8, 0, 0, 0));
        Button del = removeButton(() -> {
            phonesBox.removeView(line);
            phoneRows.remove(r);
        });
        line.addView(del);
        phonesBox.addView(line, Ui.margins(this, -1, -2, 0, phoneRows.isEmpty() ? 0 : 8, 0, 0));
        phoneRows.add(r);
        return r;
    }

    private Row addEmailRow(String value, int type, String custom) {
        Row r = new Row();
        r.type = type;
        r.custom = custom;
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        r.value = Ui.input(this, "Email", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        if (value != null) r.value.setText(value);
        line.addView(r.value, new LinearLayout.LayoutParams(0, -2, 1));
        r.typeBtn = Ui.button(this, typeName(r, EMAIL_TYPES, EMAIL_NAMES), Ui.LIGHT, Ui.DARK);
        r.typeBtn.setTextSize(14);
        r.typeBtn.setOnClickListener(v -> chooseType(r, EMAIL_TYPES, EMAIL_NAMES));
        line.addView(r.typeBtn, Ui.margins(this, -2, Ui.dp(this, 44), 8, 0, 0, 0));
        line.addView(removeButton(() -> {
            emailsBox.removeView(line);
            emailRows.remove(r);
        }));
        emailsBox.addView(line, Ui.margins(this, -1, -2, 0, emailRows.isEmpty() ? 0 : 8, 0, 0));
        emailRows.add(r);
        return r;
    }

    private Button removeButton(Runnable r) {
        Button b = Ui.button(this, "✕", Ui.BG, Ui.GREY);
        b.setOnClickListener(v -> r.run());
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        return b;
    }

    private static String typeName(Row r, int[] types, String[] names) {
        for (int i = 0; i < types.length; i++) if (types[i] == r.type) return names[i];
        if (r.custom != null && !r.custom.isEmpty()) return r.custom;
        return names[names.length - 1];
    }

    private void chooseType(Row r, int[] types, String[] names) {
        new AlertDialog.Builder(this).setItems(names, (d, w) -> {
            r.type = types[w];
            r.custom = null;
            r.typeBtn.setText(names[w]);
        }).show();
    }

    private void chooseBirthday() {
        Calendar c = Calendar.getInstance();
        c.set(1970, 0, 1);
        if (birthday != null && birthday.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
            try {
                c.setTime(new SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).parse(birthday.substring(0, 10)));
            } catch (Exception ignored) {
            }
        }
        DatePickerDialog dlg = new DatePickerDialog(this, (view, y, m, day) -> {
            birthday = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, day);
            paintBirthday();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
        if (birthday != null) {
            dlg.setButton(DatePickerDialog.BUTTON_NEUTRAL, "Remove", (d, w) -> {
                birthday = null;
                paintBirthday();
            });
        }
        dlg.show();
    }

    private void paintBirthday() {
        if (birthday == null) {
            birthdayBtn.setText("🎂 Add birthday");
            return;
        }
        String shown = birthday;
        try {
            if (birthday.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
                shown = new SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(
                        new SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).parse(birthday.substring(0, 10)));
            } else if (birthday.matches("--\\d{2}-\\d{2}")) {
                shown = new SimpleDateFormat("d MMMM", Locale.ENGLISH).format(
                        new SimpleDateFormat("MM-dd", Locale.ENGLISH).parse(birthday.substring(2)));
            }
        } catch (Exception ignored) {
        }
        birthdayBtn.setText("🎂 " + shown);
    }

    // ------------------------------------------------------------------ account

    private void setNew() {
        setTitle("New contact");
        saveTo = Accounts.saveTo(this);
        paintAccount();
        addPhoneRow(null, Phone.TYPE_MOBILE, null, false);
        addEmailRow(null, Email.TYPE_HOME, null);
        Intent i = getIntent();
        if (Intent.ACTION_INSERT_OR_EDIT.equals(i.getAction())) {
            Button existing = Ui.button(this, "Add to an existing contact instead", Ui.LIGHT, Ui.BLUE);
            existing.setOnClickListener(v -> {
                try {
                    startActivityForResult(new Intent(this, PickActivity.class), REQ_PICK_EXISTING);
                } catch (RuntimeException ignored) {
                }
            });
            LinearLayout form = (LinearLayout) accountView.getParent();
            form.addView(existing, form.indexOfChild(accountView) + 1,
                    Ui.margins(this, -1, Ui.dp(this, 44), 0, 10, 0, 0));
        }
    }

    private void paintAccount() {
        if (rawId >= 0) {
            boolean gmail = rawAccountLabel != null && rawAccountLabel.startsWith("Gmail");
            accountView.setText(gmail ? "☁️ Saved in " + rawAccountLabel : "📱 Saved in: " + rawAccountLabel);
            accountView.setTextColor(gmail ? Ui.GREEN : Ui.ORANGE);
            accountView.setBackground(Ui.round(gmail ? Ui.GREEN_BG : Ui.YELLOW_BG, Ui.dp(this, 12)));
            accountView.setClickable(false);
            return;
        }
        if (saveTo != null) {
            accountView.setText("☁️ Will be saved in Gmail: " + saveTo.name + "   ▾");
            accountView.setTextColor(Ui.GREEN);
            accountView.setBackground(Ui.ripple(Ui.GREEN_BG, Ui.dp(this, 12)));
        } else {
            boolean none = Accounts.google(this).isEmpty();
            accountView.setText(none ? "📱 Will be saved on this phone only (no Gmail account on the phone)"
                    : "📱 Will be saved on this phone only — not backed up   ▾");
            accountView.setTextColor(Ui.ORANGE);
            accountView.setBackground(Ui.ripple(Ui.YELLOW_BG, Ui.dp(this, 12)));
        }
    }

    private void chooseAccount() {
        if (rawId >= 0) return;
        List<Account> accounts = Accounts.google(this);
        List<String> names = new ArrayList<>();
        for (Account a : accounts) names.add("Gmail: " + a.name);
        names.add("This phone only (not backed up)");
        new AlertDialog.Builder(this).setTitle("Save this contact in")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    saveTo = w < accounts.size() ? accounts.get(w) : null;
                    saveToChosen = true;
                    paintAccount();
                }).show();
    }

    // ------------------------------------------------------------------ fill in

    /** "Add to contacts" from Private Dialer / Messages / WhatsApp: name, numbers, email are given. */
    private void prefillFromIntent(Intent i) {
        Bundle ex = i.getExtras();
        if (ex == null) return;
        String n = ex.getString(Insert.NAME);
        if (n != null) name.setText(n);
        List<String> phones = new ArrayList<>();
        for (String k : new String[]{Insert.PHONE, Insert.SECONDARY_PHONE, Insert.TERTIARY_PHONE}) {
            Object v = ex.get(k);
            if (v != null && !v.toString().trim().isEmpty()) phones.add(v.toString().trim());
        }
        List<String> emails = new ArrayList<>();
        for (String k : new String[]{Insert.EMAIL, Insert.SECONDARY_EMAIL, Insert.TERTIARY_EMAIL}) {
            Object v = ex.get(k);
            if (v != null && !v.toString().trim().isEmpty()) emails.add(v.toString().trim());
        }
        try {
            ArrayList<ContentValues> data = ex.getParcelableArrayList(Insert.DATA);
            if (data != null) {
                for (ContentValues cv : data) {
                    String mime = cv.getAsString(Data.MIMETYPE);
                    String v = cv.getAsString("data1");
                    if (v == null) continue;
                    if (Phone.CONTENT_ITEM_TYPE.equals(mime)) phones.add(v);
                    else if (Email.CONTENT_ITEM_TYPE.equals(mime)) emails.add(v);
                    else if (StructuredName.CONTENT_ITEM_TYPE.equals(mime) && name.length() == 0) name.setText(v);
                }
            }
        } catch (RuntimeException ignored) {
        }
        addValues(phones, emails);
        String postal = ex.getString(Insert.POSTAL);
        if (postal != null) address.setText(postal);
        String comp = ex.getString(Insert.COMPANY);
        if (comp != null) company.setText(comp);
        String job = ex.getString(Insert.JOB_TITLE);
        if (job != null) jobTitle.setText(job);
        String note = ex.getString(Insert.NOTES);
        if (note != null) notes.setText(note);
        if (!phones.isEmpty() && name.length() == 0) name.requestFocus();
    }

    /** Puts numbers / emails into empty lines first, then new lines; skips ones already there. */
    private void addValues(List<String> phones, List<String> emails) {
        outer:
        for (String p : phones) {
            for (Row r : phoneRows) if (Num.same(r.value.getText().toString(), p)) continue outer;
            Row empty = null;
            for (Row r : phoneRows) if (r.value.length() == 0) empty = r;
            if (empty != null) empty.value.setText(p);
            else addPhoneRow(p, Phone.TYPE_MOBILE, null, false);
        }
        outer2:
        for (String e : emails) {
            for (Row r : emailRows) if (r.value.getText().toString().trim().equalsIgnoreCase(e)) continue outer2;
            Row empty = null;
            for (Row r : emailRows) if (r.value.length() == 0) empty = r;
            if (empty != null) empty.value.setText(e);
            else addEmailRow(e, Email.TYPE_HOME, null);
        }
    }

    private static final class Loaded {
        String name, address, company, title, website, note, birthday, accountLabel;
        long rawId = -1;
        boolean photo;
        final List<String[]> phones = new ArrayList<>();   // value, type, label, primary
        final List<String[]> emails = new ArrayList<>();
    }

    /** Loads the contact's Gmail copy (or its editable copy) into the form. */
    private void loadExisting(boolean keepIntentExtras) {
        long cid = contactId;
        io.execute(() -> {
            Store.Detail d = Store.detail(this, cid);
            Loaded l = new Loaded();
            if (d != null) {
                Store.Raw raw = d.editable();
                if (raw != null) {
                    l.rawId = raw.id;
                    l.accountLabel = Accounts.isGoogle(raw.type) ? "Gmail: " + raw.account : Accounts.label(raw.type);
                    readRaw(raw.id, l);
                }
                if (l.name == null || l.name.isEmpty()) l.name = d.name;
            }
            main.post(() -> {
                if (d == null || l.rawId < 0) {
                    Act.toast(this, "This contact can't be edited here");
                    finish();
                    return;
                }
                showLoaded(l, keepIntentExtras);
            });
        });
    }

    private void readRaw(long raw, Loaded l) {
        try (Cursor cur = getContentResolver().query(Data.CONTENT_URI, new String[]{Data.MIMETYPE, "data1", "data2",
                        "data3", "data4", Data.IS_SUPER_PRIMARY, Photo.PHOTO},
                Data.RAW_CONTACT_ID + "=?", new String[]{String.valueOf(raw)}, null)) {
            while (cur != null && cur.moveToNext()) {
                String mime = cur.getString(0);
                if (mime == null) continue;
                if (mime.equals(Photo.CONTENT_ITEM_TYPE)) {
                    if (!cur.isNull(6)) l.photo = true;
                    continue;
                }
                String v = cur.getString(1);
                if (mime.equals(Organization.CONTENT_ITEM_TYPE)) {
                    if (l.company == null) l.company = v;
                    if (l.title == null) l.title = cur.getString(4);
                    continue;
                }
                if (v == null || v.trim().isEmpty()) continue;
                switch (mime) {
                    case StructuredName.CONTENT_ITEM_TYPE:
                        if (l.name == null) l.name = v;
                        break;
                    case Phone.CONTENT_ITEM_TYPE:
                        l.phones.add(new String[]{v, cur.getString(2), cur.getString(3), cur.getInt(5) != 0 ? "1" : "0"});
                        break;
                    case Email.CONTENT_ITEM_TYPE:
                        l.emails.add(new String[]{v, cur.getString(2), cur.getString(3)});
                        break;
                    case StructuredPostal.CONTENT_ITEM_TYPE:
                        if (l.address == null) l.address = v;
                        break;
                    case Website.CONTENT_ITEM_TYPE:
                        if (l.website == null) l.website = v;
                        break;
                    case Note.CONTENT_ITEM_TYPE:
                        if (l.note == null) l.note = v;
                        break;
                    case Event.CONTENT_ITEM_TYPE:
                        if (String.valueOf(Event.TYPE_BIRTHDAY).equals(cur.getString(2)) && l.birthday == null) l.birthday = v;
                        break;
                    default:
                        break;
                }
            }
        } catch (RuntimeException ignored) {
        }
    }

    private void showLoaded(Loaded l, boolean keepIntentExtras) {
        setTitle("Edit contact");
        rawId = l.rawId;
        rawAccountLabel = l.accountLabel;
        paintAccount();
        // keep anything the user typed (when adding to an existing contact)
        List<String> typedPhones = new ArrayList<>(), typedEmails = new ArrayList<>();
        if (keepIntentExtras) {
            for (Row r : phoneRows) if (r.value.length() > 0) typedPhones.add(r.value.getText().toString().trim());
            for (Row r : emailRows) if (r.value.length() > 0) typedEmails.add(r.value.getText().toString().trim());
        }
        phonesBox.removeAllViews();
        phoneRows.clear();
        emailsBox.removeAllViews();
        emailRows.clear();
        name.setText(l.name == null ? "" : l.name);
        for (String[] p : l.phones) {
            addPhoneRow(p[0], p[1] == null ? Phone.TYPE_MOBILE : parseInt(p[1], Phone.TYPE_MOBILE), p[2], "1".equals(p[3]));
        }
        if (phoneRows.isEmpty()) addPhoneRow(null, Phone.TYPE_MOBILE, null, false);
        for (String[] e : l.emails) addEmailRow(e[0], e[1] == null ? Email.TYPE_HOME : parseInt(e[1], Email.TYPE_HOME), e[2]);
        if (emailRows.isEmpty()) addEmailRow(null, Email.TYPE_HOME, null);
        if (keepIntentExtras) addValues(typedPhones, typedEmails);
        if (l.address != null) address.setText(l.address);
        if (l.company != null) company.setText(l.company);
        if (l.title != null) jobTitle.setText(l.title);
        if (l.website != null) website.setText(l.website);
        if (l.note != null) notes.setText(l.note);
        birthday = l.birthday;
        paintBirthday();
        hadPhoto = l.photo;
        if (l.photo) {
            avatar.setText(Ui.initial(l.name));
            Photos.bind(this, avatar, contactId, true);
        }
    }

    private static int parseInt(String s, int dflt) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return dflt;
        }
    }

    // ------------------------------------------------------------------ photo

    private void photoMenu() {
        List<String> items = new ArrayList<>();
        items.add("🖼  Choose from gallery");
        boolean has = (hadPhoto && !photoChanged) || newPhoto != null;
        if (has) items.add("🗑  Remove photo");
        new AlertDialog.Builder(this).setItems(items.toArray(new String[0]), (d, w) -> {
            if (w == 0) {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(Intent.createChooser(i, "Choose photo"), REQ_PHOTO);
                } catch (RuntimeException e) {
                    Act.toast(this, "No gallery app found");
                }
            } else {
                newPhoto = null;
                photoChanged = true;
                avatar.setText("📷");
                avatar.setBackground(Ui.avatar(this, name.getText().toString(), false).getBackground());
            }
        }).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_PHOTO && data.getData() != null) {
            Uri u = data.getData();
            io.execute(() -> {
                Bitmap b = decode(u);
                byte[] bytes = b == null ? null : Photos.forContact(b);
                Bitmap round = b == null ? null : Photos.circle(b, Ui.dp(this, 96));
                main.post(() -> {
                    if (bytes == null) {
                        Act.toast(this, "Could not open that picture");
                        return;
                    }
                    newPhoto = bytes;
                    photoChanged = true;
                    avatar.setText("");
                    avatar.setBackground(new BitmapDrawable(getResources(), round));
                });
            });
        } else if (req == REQ_PICK_EXISTING && data.getData() != null) {
            Uri u = data.getData();
            io.execute(() -> {
                long id = Store.resolve(this, u);
                main.post(() -> {
                    if (id < 0) return;
                    contactId = id;
                    loadExisting(true);
                });
            });
        }
    }

    private Bitmap decode(Uri u) {
        try {
            ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), u);
            return ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                if (big > 1600) decoder.setTargetSampleSize(big / 1200);
            });
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ save

    private void save() {
        if (saving) return;
        String n = name.getText().toString().trim();
        List<Row> phones = new ArrayList<>();
        for (Row r : phoneRows) if (r.value.getText().toString().trim().length() > 0) phones.add(r);
        List<Row> emails = new ArrayList<>();
        for (Row r : emailRows) if (r.value.getText().toString().trim().length() > 0) emails.add(r);
        if (n.isEmpty() && phones.isEmpty()) {
            Act.toast(this, "Type a name or a phone number");
            name.requestFocus();
            return;
        }
        if (rawId < 0 && saveTo == null && !saveToChosen && !Accounts.google(this).isEmpty()) {
            saveTo = Accounts.saveTo(this);
        }
        saving = true;
        Form form = new Form();
        form.name = n;
        for (Row r : phones) form.phones.add(new Object[]{r.value.getText().toString().trim(), r.type, r.custom, r.primary});
        for (Row r : emails) form.emails.add(new Object[]{r.value.getText().toString().trim(), r.type, r.custom});
        form.address = address.getText().toString().trim();
        form.company = company.getText().toString().trim();
        form.title = jobTitle.getText().toString().trim();
        form.website = website.getText().toString().trim();
        form.note = notes.getText().toString().trim();
        form.birthday = birthday;
        long raw = rawId;
        Account acc = saveTo;
        io.execute(() -> {
            Uri result = write(raw, acc, form);
            main.post(() -> {
                saving = false;
                if (result == null) {
                    Act.toast(this, "Could not save the contact");
                    return;
                }
                if (acc != null && raw < 0) Accounts.syncNow(acc);
                Act.toast(this, raw < 0 && acc != null ? "Saved in Gmail ☁️" : "Saved");
                Photos.forget(contactId);
                String action = getIntent().getAction();
                if (action != null && !Intent.ACTION_MAIN.equals(action)) {
                    setResult(RESULT_OK, new Intent().setData(result));
                } else if (raw < 0) {
                    long id = Store.resolve(this, result);
                    if (id >= 0) Act.openContact(this, id);
                }
                finish();
            });
        });
    }

    private static final class Form {
        String name, address, company, title, website, note, birthday;
        final List<Object[]> phones = new ArrayList<>(), emails = new ArrayList<>();
    }

    /** Writes the form. raw < 0 = new contact in account acc (null = phone only). Returns the contact link. */
    private Uri write(long raw, Account acc, Form f) {
        ContentResolver cr = getContentResolver();
        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        boolean isNew = raw < 0;
        if (isNew) {
            ops.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                    .withValue(RawContacts.ACCOUNT_TYPE, acc == null ? null : acc.type)
                    .withValue(RawContacts.ACCOUNT_NAME, acc == null ? null : acc.name)
                    .build());
        } else {
            String sel = Data.RAW_CONTACT_ID + "=? AND " + Data.MIMETYPE + " IN (?,?,?,?,?,?,?)";
            ops.add(ContentProviderOperation.newDelete(Data.CONTENT_URI)
                    .withSelection(sel, new String[]{String.valueOf(raw), StructuredName.CONTENT_ITEM_TYPE,
                            Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, StructuredPostal.CONTENT_ITEM_TYPE,
                            Organization.CONTENT_ITEM_TYPE, Website.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE})
                    .build());
            ops.add(ContentProviderOperation.newDelete(Data.CONTENT_URI)
                    .withSelection(Data.RAW_CONTACT_ID + "=? AND " + Data.MIMETYPE + "=? AND data2=?",
                            new String[]{String.valueOf(raw), Event.CONTENT_ITEM_TYPE, String.valueOf(Event.TYPE_BIRTHDAY)})
                    .build());
            if (photoChanged) {
                ops.add(ContentProviderOperation.newDelete(Data.CONTENT_URI)
                        .withSelection(Data.RAW_CONTACT_ID + "=? AND " + Data.MIMETYPE + "=?",
                                new String[]{String.valueOf(raw), Photo.CONTENT_ITEM_TYPE})
                        .build());
            }
        }
        if (!f.name.isEmpty()) ops.add(data(raw, StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, f.name).build());
        boolean anyPrimary = false;
        for (Object[] p : f.phones) anyPrimary |= (Boolean) p[3];
        for (int i = 0; i < f.phones.size(); i++) {
            Object[] p = f.phones.get(i);
            ContentProviderOperation.Builder b = data(raw, Phone.CONTENT_ITEM_TYPE)
                    .withValue(Phone.NUMBER, p[0])
                    .withValue(Phone.TYPE, p[1]);
            if (p[2] != null && (Integer) p[1] == Phone.TYPE_CUSTOM) b.withValue(Phone.LABEL, p[2]);
            if ((Boolean) p[3] || (!anyPrimary && i == 0 && f.phones.size() > 1)) {
                b.withValue(Data.IS_PRIMARY, 1).withValue(Data.IS_SUPER_PRIMARY, 1);
            }
            ops.add(b.build());
        }
        for (Object[] e : f.emails) {
            ContentProviderOperation.Builder b = data(raw, Email.CONTENT_ITEM_TYPE)
                    .withValue(Email.ADDRESS, e[0])
                    .withValue(Email.TYPE, e[1]);
            if (e[2] != null && (Integer) e[1] == Email.TYPE_CUSTOM) b.withValue(Email.LABEL, e[2]);
            ops.add(b.build());
        }
        if (!f.address.isEmpty()) {
            ops.add(data(raw, StructuredPostal.CONTENT_ITEM_TYPE)
                    .withValue(StructuredPostal.FORMATTED_ADDRESS, f.address)
                    .withValue(StructuredPostal.TYPE, StructuredPostal.TYPE_HOME).build());
        }
        if (!f.company.isEmpty() || !f.title.isEmpty()) {
            ContentProviderOperation.Builder b = data(raw, Organization.CONTENT_ITEM_TYPE)
                    .withValue(Organization.TYPE, Organization.TYPE_WORK);
            if (!f.company.isEmpty()) b.withValue(Organization.COMPANY, f.company);
            if (!f.title.isEmpty()) b.withValue(Organization.TITLE, f.title);
            ops.add(b.build());
        }
        if (f.birthday != null) {
            ops.add(data(raw, Event.CONTENT_ITEM_TYPE).withValue(Event.START_DATE, f.birthday)
                    .withValue(Event.TYPE, Event.TYPE_BIRTHDAY).build());
        }
        if (!f.website.isEmpty()) {
            ops.add(data(raw, Website.CONTENT_ITEM_TYPE).withValue(Website.URL, f.website)
                    .withValue(Website.TYPE, Website.TYPE_OTHER).build());
        }
        if (!f.note.isEmpty()) ops.add(data(raw, Note.CONTENT_ITEM_TYPE).withValue(Note.NOTE, f.note).build());
        if (newPhoto != null) {
            ops.add(data(raw, Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, newPhoto).build());
        }
        try {
            ContentProviderResult[] res = cr.applyBatch(ContactsContract.AUTHORITY, ops);
            Uri rawUri = isNew ? res[0].uri : android.content.ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw);
            Uri lookup = RawContacts.getContactLookupUri(cr, rawUri);
            return lookup != null ? lookup : rawUri;
        } catch (Exception e) {
            return null;
        }
    }

    private static ContentProviderOperation.Builder data(long raw, String mime) {
        ContentProviderOperation.Builder b = ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValue(Data.MIMETYPE, mime);
        if (raw < 0) b.withValueBackReference(Data.RAW_CONTACT_ID, 0);
        else b.withValue(Data.RAW_CONTACT_ID, raw);
        return b;
    }
}
