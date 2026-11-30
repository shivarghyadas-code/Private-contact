package com.shivarghya.contacts;

import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract.Contacts;
import android.util.LruCache;
import android.widget.TextView;

import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Contact photos, loaded in the background, cut into circles and kept in memory. */
final class Photos {
    private Photos() {}

    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(300);
    private static final Set<String> NONE = ConcurrentHashMap.newKeySet();
    private static final ExecutorService IO = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Shows the contact's photo on the avatar circle (the initial stays if there is no photo). */
    static void bind(Context c, TextView avatar, long contactId, boolean large) {
        String key = contactId + (large ? "L" : "s");
        avatar.setTag(key);
        Bitmap b = CACHE.get(key);
        if (b != null) {
            show(avatar, b);
            return;
        }
        if (NONE.contains(key)) return;
        Context app = c.getApplicationContext();
        int size = avatar.getLayoutParams() != null && avatar.getLayoutParams().width > 0
                ? avatar.getLayoutParams().width : Ui.dp(c, large ? 96 : 48);
        IO.execute(() -> {
            Bitmap raw = load(app, contactId, large);
            Bitmap round = raw == null ? null : circle(raw, size);
            if (round == null) NONE.add(key);
            else CACHE.put(key, round);
            MAIN.post(() -> {
                if (round != null && key.equals(avatar.getTag())) show(avatar, round);
            });
        });
    }

    static void forget(long contactId) {
        CACHE.remove(contactId + "L");
        CACHE.remove(contactId + "s");
        NONE.remove(contactId + "L");
        NONE.remove(contactId + "s");
    }

    static void clear() {
        CACHE.evictAll();
        NONE.clear();
    }

    private static void show(TextView avatar, Bitmap b) {
        avatar.setText("");
        avatar.setBackground(new BitmapDrawable(avatar.getResources(), b));
    }

    private static Bitmap load(Context c, long id, boolean large) {
        try (InputStream in = Contacts.openContactPhotoInputStream(c.getContentResolver(),
                ContentUris.withAppendedId(Contacts.CONTENT_URI, id), large)) {
            return in == null ? null : BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    static Bitmap circle(Bitmap src, int size) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        BitmapShader sh = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float scale = Math.max(size / (float) src.getWidth(), size / (float) src.getHeight());
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((size - src.getWidth() * scale) / 2f, (size - src.getHeight() * scale) / 2f);
        sh.setLocalMatrix(m);
        p.setShader(sh);
        cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
        return out;
    }

    /** Square, at most 720 px, as JPEG bytes — what the contacts database stores (and Gmail syncs). */
    static byte[] forContact(Bitmap src) {
        int side = Math.min(src.getWidth(), src.getHeight());
        Bitmap sq = Bitmap.createBitmap(src, (src.getWidth() - side) / 2, (src.getHeight() - side) / 2, side, side);
        int target = Math.min(720, side);
        Bitmap scaled = target == side ? sq : Bitmap.createScaledBitmap(sq, target, target, true);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out);
        return out.toByteArray();
    }
}
