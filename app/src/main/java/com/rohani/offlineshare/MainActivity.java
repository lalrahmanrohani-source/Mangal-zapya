package com.rohani.offlineshare;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity implements Net.Listener {

    private TextView statusView, ipView, progressView;
    private EditText ipInput;
    private Ringtone ring;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0D47A1);
        Net.get().start(this);

        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }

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

        ipView = text("ستاسو IP: ...", 15, 0xFF333333, false);
        statusView = text("", 16, 0xFFC62828, true);
        box.addView(ipView);
        box.addView(statusView);

        ipInput = new EditText(this);
        ipInput.setHint("د بل موبایل IP (لکه 192.168.43.1)");
        ipInput.setKeyListener(DigitsKeyListener.getInstance("0123456789."));
        ipInput.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(ipInput);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button connect = new Button(this);
        connect.setText("وصل شه");
        Button disconnect = new Button(this);
        disconnect.setText("پرې کړه");
        btns.addView(connect, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(disconnect, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(btns);

        progressView = text("", 14, 0xFF555555, false);
        progressView.setPadding(0, dp(6), 0, 0);
        box.addView(progressView);

        root.addView(box);

        connect.setOnClickListener(v -> {
            String ip = ipInput.getText().toString().trim();
            if (ip.isEmpty()) { toast("د بل موبایل IP ولیکئ"); return; }
            Net.get().connect(ip);
        });
        disconnect.setOnClickListener(v -> Net.get().disconnect());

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

    @Override
    protected void onResume() {
        super.onResume();
        new Thread(() -> {
            final String ip = Net.localIp();
            runOnUiThread(() -> ipView.setText("ستاسو IP: " + ip));
        }).start();
    }

    @Override
    protected void onDestroy() {
        stopRing();
        Net.get().removeListener(this);
        super.onDestroy();
    }

    private void onCard(int id) {
        switch (id) {
            case 0:
                startActivity(new Intent(this, ChatActivity.class));
                break;
            case 1:
                pick("image/*");
                break;
            case 2:
                pick("*/*");
                break;
            case 3:
                pick("application/vnd.android.package-archive");
                break;
            case 4:
                pick("video/*");
                break;
            case 5:
                pick("audio/*");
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
                .setMessage("Mangal Zapya\nنسخه: 1.0\n\n"
                        + "جوړوونکی: لعل الرحمن روحانی\n\n"
                        + "دا اپ پرته له انټرنېټ څخه د لوکل وای‌فای له لارې "
                        + "پیغامونه، عکسونه، فایلونه، اپلیکیشنونه، فلمونه، سندرې لېږي "
                        + "او غږیز او ویډیو کالونه کوي.")
                .setPositiveButton("سمه ده", null)
                .show();
    }

    // ----- calls -----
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
        if (connected) {
            statusView.setText("وصل دی: " + peer);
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
