package com.rohani.offlineshare;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

public class MediaActivity extends Activity {

    public static final String TYPE = "type";

    private String type = "photo";
    private LinearLayout list;
    private TextView countView;
    private final LinkedHashMap<String, Uri> pickedUri = new LinkedHashMap<>();
    private final LinkedHashMap<String, String[]> pickedApp = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0D47A1);
        type = getIntent().getStringExtra(TYPE);
        if (type == null) type = "photo";

        String title;
        if (type.equals("audio")) title = "🎵 سندرې";
        else if (type.equals("video")) title = "🎬 فلمونه / ویډیو";
        else if (type.equals("app")) title = "📦 اپلیکیشنونه";
        else title = "🖼 عکسونه";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF1F4F9);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF1565C0);
        bar.setPadding(dp(12), dp(8), dp(12), dp(8));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        bar.addView(t, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        countView = new TextView(this);
        countView.setTextColor(Color.WHITE);
        countView.setTextSize(14);
        bar.addView(countView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        Button send = new Button(this);
        send.setText("ولېږه");
        bar.addView(send, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(bar);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        updateCount();

        send.setOnClickListener(v -> sendAll());
        checkAndLoad();
    }

    // ---------- permissions ----------
    private String[] needed() {
        if (type.equals("app")) return new String[0];
        if (Build.VERSION.SDK_INT >= 33) {
            if (type.equals("audio")) return new String[]{Manifest.permission.READ_MEDIA_AUDIO};
            if (type.equals("video")) return new String[]{Manifest.permission.READ_MEDIA_VIDEO};
            return new String[]{Manifest.permission.READ_MEDIA_IMAGES};
        }
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    private void checkAndLoad() {
        String[] n = needed();
        boolean ok = true;
        for (String p : n) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) ok = false;
        }
        if (ok) load();
        else requestPermissions(n, 20);
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        boolean ok = true;
        for (int x : g) {
            if (x != PackageManager.PERMISSION_GRANTED) ok = false;
        }
        if (ok) load();
        else {
            Toast.makeText(this, "اجازه اړینه ده", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    // ---------- loading ----------
    private void load() {
        new Thread(() -> {
            if (type.equals("app")) loadApps();
            else if (type.equals("audio")) loadAudio();
            else if (type.equals("video")) loadVideo();
            else loadPhotos();
        }).start();
    }

    private static String human(long s) {
        if (s > 1048576) return String.format(Locale.US, "%.1f MB", s / 1048576.0);
        if (s > 1024) return (s / 1024) + " KB";
        return s + " B";
    }

    private void loadPhotos() {
        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        Cursor c = getContentResolver().query(base,
                new String[]{MediaStore.Images.Media._ID,
                        MediaStore.Images.Media.DISPLAY_NAME,
                        MediaStore.Images.Media.SIZE},
                null, null, MediaStore.Images.Media.DATE_ADDED + " DESC");
        addMediaRows(c, base, true);
    }

    private void loadVideo() {
        Uri base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        Cursor c = getContentResolver().query(base,
                new String[]{MediaStore.Video.Media._ID,
                        MediaStore.Video.Media.DISPLAY_NAME,
                        MediaStore.Video.Media.SIZE},
                null, null, MediaStore.Video.Media.DATE_ADDED + " DESC");
        addMediaRows(c, base, false);
    }

    private void addMediaRows(Cursor c, Uri base, boolean image) {
        if (c == null) return;
        int n = 0;
        try {
            while (c.moveToNext() && n < 500) {
                n++;
                long id = c.getLong(0);
                String name = c.getString(1);
                long size = c.getLong(2);
                final Uri u = ContentUris.withAppendedId(base, id);
                Bitmap thumb = null;
                try {
                    if (image) {
                        thumb = MediaStore.Images.Thumbnails.getThumbnail(
                                getContentResolver(), id,
                                MediaStore.Images.Thumbnails.MICRO_KIND, null);
                    } else {
                        thumb = MediaStore.Video.Thumbnails.getThumbnail(
                                getContentResolver(), id,
                                MediaStore.Video.Thumbnails.MICRO_KIND, null);
                    }
                } catch (Exception ignored) { }
                final Bitmap tb = thumb;
                final String nm = name == null ? ("media_" + id) : name;
                final String sub = human(size);
                runOnUiThread(() -> addRow(tb, null, null, nm, sub, u, null));
            }
        } finally {
            c.close();
        }
        if (n == 0) runOnUiThread(this::empty);
    }

    private void loadAudio() {
        Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        Cursor c = getContentResolver().query(base,
                new String[]{MediaStore.Audio.Media._ID,
                        MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.ARTIST,
                        MediaStore.Audio.Media.SIZE},
                null, null, MediaStore.Audio.Media.DATE_ADDED + " DESC");
        if (c == null) { runOnUiThread(this::empty); return; }
        int n = 0;
        try {
            while (c.moveToNext() && n < 500) {
                n++;
                long id = c.getLong(0);
                String title = c.getString(1);
                String artist = c.getString(2);
                long size = c.getLong(3);
                final Uri u = ContentUris.withAppendedId(base, id);
                final String nm = title == null ? ("audio_" + id) : title;
                final String sub = (artist == null ? "" : artist + " • ") + human(size);
                runOnUiThread(() -> addRow(null, null, "🎵", nm, sub, u, null));
            }
        } finally {
            c.close();
        }
        if (n == 0) runOnUiThread(this::empty);
    }

    private void loadApps() {
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> apps = new ArrayList<>();
        for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
            boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean updated = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            if (!system || updated) apps.add(ai);
        }
        Collections.sort(apps, (a, b) -> {
            try {
                return pm.getApplicationLabel(a).toString()
                        .compareToIgnoreCase(pm.getApplicationLabel(b).toString());
            } catch (Exception e) {
                return 0;
            }
        });
        if (apps.isEmpty()) { runOnUiThread(this::empty); return; }
        for (final ApplicationInfo ai : apps) {
            Drawable icon = null;
            String label;
            try {
                icon = pm.getApplicationIcon(ai);
            } catch (Exception ignored) { }
            try {
                label = pm.getApplicationLabel(ai).toString();
            } catch (Exception e) {
                label = ai.packageName;
            }
            long size = 0;
            try { size = new File(ai.sourceDir).length(); } catch (Exception ignored) { }
            final Drawable ic = icon;
            final String nm = label;
            final String sub = human(size);
            final String path = ai.sourceDir;
            runOnUiThread(() -> addRow(null, ic, null, nm, sub, null,
                    new String[]{path, nm + ".apk"}));
        }
    }

    // ---------- UI rows ----------
    private void addRow(Bitmap bmp, Drawable dr, String iconText, String name, String sub,
                        final Uri u, final String[] app) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(8), dp(8), dp(8));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(12));
        row.setBackground(bg);

        if (iconText != null) {
            TextView ic = new TextView(this);
            ic.setText(iconText);
            ic.setTextSize(24);
            ic.setGravity(Gravity.CENTER);
            GradientDrawable ig = new GradientDrawable();
            ig.setColor(0xFFE0F2F1);
            ig.setCornerRadius(dp(12));
            ic.setBackground(ig);
            row.addView(ic, new LinearLayout.LayoutParams(dp(48), dp(48)));
        } else {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (bmp != null) iv.setImageBitmap(bmp);
            else if (dr != null) iv.setImageDrawable(dr);
            row.addView(iv, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(10), 0);
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(15);
        n.setTextColor(0xFF222222);
        n.setMaxLines(2);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(12);
        s.setTextColor(0xFF777777);
        texts.addView(n);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final CheckBox cb = new CheckBox(this);
        cb.setFocusable(false);
        cb.setClickable(false);
        row.addView(cb, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final String key = u != null ? u.toString() : app[0];
        row.setOnClickListener(v -> {
            cb.setChecked(!cb.isChecked());
            onPick(key, u, app, cb.isChecked());
        });

        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.setMargins(dp(6), dp(4), dp(6), dp(4));
        list.addView(row, rp);
    }

    private void onPick(String key, Uri u, String[] app, boolean checked) {
        if (u != null) {
            if (checked) pickedUri.put(key, u);
            else pickedUri.remove(key);
        }
        if (app != null) {
            if (checked) pickedApp.put(key, app);
            else pickedApp.remove(key);
        }
        updateCount();
    }

    private void updateCount() {
        int total = pickedUri.size() + pickedApp.size();
        countView.setText(total + " ټاکل شوي");
    }

    private void empty() {
        TextView e = new TextView(this);
        e.setText("هیڅ شی نه پیدا شو");
        e.setTextSize(16);
        e.setTextColor(0xFF666666);
        e.setGravity(Gravity.CENTER);
        e.setPadding(0, dp(40), 0, 0);
        list.addView(e);
    }

    // ---------- send ----------
    private void sendAll() {
        int total = pickedUri.size() + pickedApp.size();
        if (total == 0) {
            Toast.makeText(this, "لومړی یو څه وټاکئ", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!Net.get().isConnected()) {
            Toast.makeText(this, "لومړی له بل موبایل سره وصل شئ", Toast.LENGTH_SHORT).show();
            return;
        }
        for (Uri u : pickedUri.values()) Net.get().sendFile(u);
        for (String[] a : pickedApp.values()) Net.get().sendPath(a[0], a[1]);
        Toast.makeText(this, total + " توکی د لېږلو په لیست کې دي",
                Toast.LENGTH_SHORT).show();
        finish();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
