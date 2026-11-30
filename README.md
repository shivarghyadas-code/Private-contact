# Private Contacts

The main contacts app for Baba's Poco M3. Separate from Private Dialer. Every contact is kept in **Baba's Gmail account**, so contacts are backed up and come back on any new phone.

## What it shows for each contact

- Photo, name, work/company, and where the contact is saved (☁️ Gmail or 📱 phone only)
- Big **Call**, **SMS**, **WhatsApp**, and **WhatsApp video** buttons (plus WhatsApp voice call)
- All phone numbers (tap = call; long-press = copy / WhatsApp / "use this number when calling"), email, address (opens maps), birthday, website, notes, labels
- **Call history** with that person (all their numbers, total talk time)
- **SMS** with that person (read only; Private Messages stays the SMS app)
- **WhatsApp messages** from that person (see below)

## Tabs

| Tab | What it does |
|---|---|
| 👤 Contacts | A–Z list, search by name, number or first letters ("rk" → Ram Kumar), filter All / In Gmail / Not in Gmail, green call button on every row, long-press menu |
| ⭐ Favourites | Starred contacts + "Most called" |
| 🕘 History | All calls / missed calls; tap an unknown number to save it |
| 💬 WhatsApp | Saved WhatsApp chats |
| ✉️ Gmail | Gmail account, sync on/off, **Sync now**, "Save all phone-only contacts in Gmail", where new contacts go, find & join duplicates, save a .vcf backup |

## Gmail

- New contacts are saved straight into the Gmail account (can be changed in the Gmail tab, or per contact).
- Contacts saved only on the phone / SIM are marked **Not in Gmail**. Use **Save in Gmail** (one contact) or **Save all in Gmail** (Gmail tab) to back them up. All numbers, emails, address, birthday and photo are copied, then the phone-only copy is removed.
- The app has **no internet permission**. The phone's own Google account sync uploads the contacts (they also show at contacts.google.com). The Gmail tab warns if that sync is off and can switch it on.

## WhatsApp messages: what's possible

WhatsApp does not let any other app read its chats. Private Contacts saves each **new incoming message from WhatsApp's notification** once **Notification access** is turned on (WhatsApp tab → Turn on). After that:

- each contact's page shows what they wrote (in their own chat and in groups),
- the WhatsApp tab lists the saved chats.

What it can't show: old chats from before it was turned on, messages Baba sends from inside WhatsApp, and chats that are muted or open on the screen (no notification). Everything stays on the phone. Saved copies can be deleted from the Gmail tab.

## Works with the other apps

Private Contacts handles Android's "open contact", "add to contacts", "edit contact" and "choose a contact" requests. When Private Dialer, Private Messages or WhatsApp opens a contact or a new-contact screen, pick **Private Contacts → Always**.

## Setup on the phone

1. Install `Private-Contacts.apk`.
2. Open it → **Allow** all permissions (contacts, call history, phone, SMS).
3. **Gmail** tab: check it shows Baba's Gmail with **Contact sync is ON**. If any contacts are "only on this phone", tap **Save all in Gmail**.
4. **WhatsApp** tab → **Turn on** → switch on *Private Contacts – save WhatsApp messages*.
5. Xiaomi/Poco: Settings → Apps → Private Contacts → turn on **Autostart** (keeps WhatsApp saving working after a restart).
6. Long-press the old Contacts icon → move Private Contacts onto the home screen in its place.

## Build

GitHub Actions builds the APK on every push (`.github/workflows/build.yml`).
The signing key is `signing/release.jks.enc`, unlocked by the `KEYSTORE_PASS` repo secret, so every build is signed the same way and installs as an update.
Latest APK: https://github.com/shivarghyadas-code/Private-contact/releases/latest/download/Private-Contacts.apk
