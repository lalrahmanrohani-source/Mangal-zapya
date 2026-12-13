package com.rohani.offlineshare;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity implements Net.Listener {

    private static final int REQ_SCAN = 200;

    private TextView statusView, progressView, qrHint;
    private ImageView qrView;
    private Ringtone ring;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0D47A1);
        Net.get().start(this);
        requestStartupPermissions();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(14), dp(14), dp(14));
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView title = text("Mangal Zapya", 24, 0xFF0D47A1, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(6), 0, dp(12));
        root.addView(title);

        // ----- connection box -----
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackground(round(Color.WHITE, 16));

        statusView = text("", 16, 0xFFC62828, true);
        statusView.setGravity(Gravity.CENTER);
        box.addView(statusView);

        // ----- دو لویې تڼۍ: هاتسپاټ او وای فای -----
        LinearLayout big = new LinearLayout(this);
        big.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bigP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(84));
        bigP.topMargin = dp(10);
        box.addView(big, bigP);

        big.addView(bigBtn("📡", "هاتسپاټ", 0xFFEF6C00, v -> {
            openHotspot();
        }));
        big.addView(bigBtn("📶", "وای فای سکن", 0xFF1565C0, v -> {
            scanQr();
        }));

        // ----- QR کوډ -----
        qrView = new ImageView(this);
        qrView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrView.setBackground(round(0xFFEEEEEE, 12));
        qrView.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(dp(190), dp(190));
        qp.gravity = Gravity.CENTER_HORIZONTAL;
        qp.topMargin = dp(12);
        box.addView(qrView, qp);

        qrHint = text("", 13, 0xFF666666, false);
        qrHint.setGravity(Gravity.CENTER);
        qrHint.setPadding(dp(4), dp(8), dp(4), 0);
        box.addView(qrHint);

        // ----- کوچنۍ تڼۍ -----
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(8);
        box.addView(btns, bp);

        btns.addView(wide("📋 لیست", v ->
                startActivity(new Intent(this, TransfersActivity.class))));
        btns.addView(wide("🔌 پرې کړه", v -> {
            Net.get().disconnect();
            toast("اتصال بند شو");
        }));

        progressView = text("", 15, 0xFF37474F, true);
        progressView.setGravity(Gravity.CENTER);
        progressView.setPadding(0, dp(6), 0, 0);
        box.addView(progressView);

        Button cancelTr = new Button(this);
        cancelTr.setText("⏹ انتقال لغوه کړه");
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(6);
        box.addView(cancelTr, cp);
        cancelTr.setOnClickListener(v -> {
            Net.get().cancelTransfer();
            toast("لغوه غوښتل شو");
        });

        root.addView(box);

        // ----- cards -----
        String[][] cards = {
                {"💬", "پیغامونه"},
                {"🖼", "عکسونه"},
                {"📁", "فایلونه"},
                {"📦", "اپلیکیشنونه"},
                {"🎬", "فلمونه / ویډیو"},
                {"🎵", "سندرې"},
                {"📞", "غږیز کال"},
                {"🎥", "ویډیو کال"},
                {"ℹ️", "د اپ په اړه"}
        };
        int[] colors = {
                0xFF1565C0, 0xFF2E7D32, 0xFFEF6C00, 0xFF6A1B9A,
                0xFFC62828, 0xFF00838F, 0xFF558B2F, 0xFFAD1457, 0xFF455A64
        };

        LinearLayout row = null;
        for (int i = 0; i < cards.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i == 0) rp.topMargin = dp(10);
                root.addView(row, rp);
            }
            final int id = i;
            View card = card(cards[i][0], cards[i][1], colors[i]);
            card.setOnClickListener(v -> onCard(id));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(110), 1f);
            lp.setMargins(dp(5), dp(5), dp(5), dp(5));
            row.addView(card, lp);
        }

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFFF1F4F9);
        sv.setFillViewport(true);
        sv.addView(root);
        setContentView(sv);

        Net.get().addListener(this);
        onStatus(Net.get().isConnected(), Net.get().getPeer());
        progressView.setText(Net.get().lastProgress);
    }

    // لویه تڼۍ: انځور + متن
    private View bigBtn(String icon, String label, int color, View.OnClickListener l) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setBackground(round(color, 16));
        c.setElevation(dp(3));
        c.setClickable(true);
        c.setFocusable(true);
        c.setOnClickListener(l);

        TextView i = text(icon, 26, Color.WHITE, false);
        i.setGravity(Gravity.CENTER);
        TextView t = text(label, 15, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        c.addView(i);
        c.addView(t);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        lp.setMargins(dp(5), 0, dp(5), 0);
        c.setLayoutParams(lp);
        return c;
    }

    // ---------- hotspot ----------
    private void openHotspot() {
        try {
            startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
            toast("دلته «Hotspot» روشن کړئ، بیا بېرته اپ ته راشئ");
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception ignored) { }
        }
    }

    // ---------- permissions ----------
    private void requestStartupPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 29) {
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            perms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        } else {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.NEARBY_WIFI_DEVICES);
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        perms.add(Manifest.permission.CAMERA);
        List<String> need = new ArrayList<>();
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        new Thread(() -> {
            final String ip = Net.localIp();
            final boolean ok = !ip.equals("پیدا نه شو");
            final Bitmap qr = ok ? makeQr("MZ1:" + ip) : null;
            runOnUiThread(() -> {
                if (qr != null) {
                    qrView.setImageBitmap(qr);
                    qrView.setVisibility(View.VISIBLE);
                    qrHint.setText("بل کس دا کوډ «وای فای سکن» کېکاږي او سکن یې کړي → اتومات وصلېږي");
                    qrHint.setTextColor(0xFF666666);
                } else {
                    qrView.setVisibility(View.GONE);
                    qrHint.setText("⚠️ هاټسپاټ یا وای فای نه دی روشن — «📡 هاتسپاټ» کېکاږئ او روشن یې کړئ");
                    qrHint.setTextColor(0xFFC62828);
                }
            });
        }).start();
    }

    @Override
    protected void onDestroy() {
        stopRing();
        Net.get().removeListener(this);
        super.onDestroy();
    }

    private Bitmap makeQr(String content) {
        try {
            QRCodeWriter w = new QRCodeWriter();
            BitMatrix m = w.encode(content, BarcodeFormat.QR_CODE, 500, 500);
            Bitmap b = Bitmap.createBitmap(500, 500, Bitmap.Config.RGB_565);
            for (int x = 0; x < 500; x++) {
                for (int y = 0; y < 500; y++) {
                    b.setPixel(x, y, m.get(x, y) ? Color.BLACK : Color.WHITE);
                }
            }
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    private void scanQr() {
        try {
            startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN);
        } catch (Exception e) {
            toast("سکن پیل نه شو");
        }
    }

    private Button wide(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------- cards ----------
    private void onCard(int id) {
        switch (id) {
            case 0:
                startActivity(new Intent(this, ChatActivity.class));
                break;
            case 1:
                openMedia("photo");
                break;
            case 2:
                pick("*/*");
                break;
            case 3:
                openMedia("app");
                break;
            case 4:
                openMedia("video");
                break;
            case 5:
                openMedia("audio");
                break;
            case 6:
                startCall("voice");
                break;
            case 7:
                startCall("video");
                break;
            case 8:
                about();
                break;
        }
    }

    private void openMedia(String t) {
        if (!Net.get().isConnected()) {
            toast("لومړی له بل موبایل سره وصل شئ");
            return;
        }
        startActivity(new Intent(this, MediaActivity.class)
                .putExtra(MediaActivity.TYPE, t));
    }

    private void pick(String mime) {
        if (!Net.get().isConnected()) {
            toast("لومړی له بل موبایل سره وصل شئ");
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, 100);
        } catch (Exception e) {
            toast("د فایل انتخابوونکی پیدا نه شو");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SCAN) {
            if (res == RESULT_OK && data != null) {
                String c = data.getStringExtra(ScanActivity.RESULT);
                if (c != null) {
                    if (c.startsWith("MZ1:")) c = c.substring(4);
                    if (c.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
                        toast("کوډ لوستل شو — وصل کېږي...");
                        Net.get().connect(c);
                    } else {
                        toast("دا د Mangal Zapya کوډ نه دی");
                    }
                }
            }
            return;
        }
        if (req != 100 || res != RESULT_OK || data == null) return;
        ClipData cd = data.getClipData();
        if (cd != null) {
            for (int i = 0; i < cd.getItemCount(); i++) {
                Net.get().sendFile(cd.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            Net.get().sendFile(data.getData());
        }
    }

    private void about() {
        new AlertDialog.Builder(this)
                .setTitle("د اپ په اړه")
                .setMessage("Mangal Zapya\nنسخه: 1.2\n\n"
                        + "جوړوونکی: لعل الرحمن روحانی\n\n"
                        + "دا اپ پرته له انټرنېټ څخه د لوکل وای‌فای له لارې "
                        + "پیغامونه، عکسونه، فایلونه، اپلیکیشنونه، فلمونه، سندرې لېږي، "
                        + "غږیز او ویډیو کالونه کوي او له څو موبایلونو سره یو وخت وصلېدای شي.")
                .setPositiveButton("سمه ده", null)
                .show();
    }

    private void startCall(String mode) {
        if (!Net.get().isConnected()) { toast("لومړی له بل موبایل سره وصل شئ"); return; }
        Intent i = new Intent(this, CallActivity.class);
        i.putExtra("mode", mode);
        startActivity(i);
    }

    @Override
    public void onCall(String cmd) {
        if (!cmd.startsWith("RING:")) return;
        if (CallActivity.active != null) { Net.get().sendCall("BUSY"); return; }
        final String mode = cmd.substring(5);
        try {
            ring = RingtoneManager.getRingtone(this,
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
            ring.play();
        } catch (Exception ignored) { }
        try {
            new AlertDialog.Builder(this)
                    .setTitle("نوی کال")
                    .setMessage((mode.equals("video") ? "🎥 ویډیو کال" : "📞 غږیز کال")
                            + " له " + Net.get().getPeer() + " څخه")
                    .setCancelable(false)
                    .setPositiveButton("قبوله کړه", (d, w) -> {
                        stopRing();
                        Intent i = new Intent(this, CallActivity.class);
                        i.putExtra("mode", mode);
                        i.putExtra("callee", true);
                        startActivity(i);
                    })
                    .setNegativeButton("رد کړه", (d, w) -> {
                        stopRing();
                        Net.get().sendCall("REJECT");
                    })
                    .show();
        } catch (Exception ignored) { }
    }

    private void stopRing() {
        if (ring != null) {
            try { ring.stop(); } catch (Exception ignored) { }
            ring = null;
        }
    }

    // ----- Net.Listener -----
    @Override
    public void onStatus(boolean connected, String peer) {
        int n = Net.get().peerCount();
        if (connected && n > 0) {
            statusView.setText("وصل دی (" + n + " کس): " + peer);
            statusView.setTextColor(0xFF2E7D32);
        } else {
            statusView.setText("وصل نه دی");
            statusView.setTextColor(0xFFC62828);
        }
    }

    @Override
    public void onMessage(String text, boolean mine) {
        if (!mine && !Net.get().chatOpen) toast("نوی پیغام: " + text);
    }

    @Override
    public void onProgress(String text) {
        progressView.setText(text);
    }

    // ----- UI helpers -----
    private View card(String icon, String label, int color) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setBackground(round(color, 18));
        c.setElevation(dp(3));
        TextView i = text(icon, 30, Color.WHITE, false);
        i.setGravity(Gravity.CENTER);
        TextView l = text(label, 16, Color.WHITE, true);
        l.setGravity(Gravity.CENTER);
        c.addView(i);
        c.addView(l);
        return c;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
