package com.rohani.offlineshare;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class TransfersActivity extends Activity implements Net.Listener {

    private LinearLayout list;
    private TextView overallText;
    private ProgressBar overallBar;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            rebuild();
            if (!isFinishing()) ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0D47A1);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF1F4F9);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF1565C0);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView title = new TextView(this);
        title.setText("📋 د انتقال لیست");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button back = new Button(this);
        back.setText("بېرته");
        bar.addView(back, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(bar);

        back.setOnClickListener(v -> finish());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(14));
        card.setBackground(g);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.setMargins(dp(10), dp(10), dp(10), dp(4));
        root.addView(card, cp);

        overallText = new TextView(this);
        overallText.setTextSize(15);
        overallText.setTextColor(0xFF37474F);
        overallText.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(overallText);

        overallBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        overallBar.setMax(100);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(16));
        bp.topMargin = dp(6);
        card.addView(overallBar, bp);

        Button cancelAll = new Button(this);
        cancelAll.setText("⏹ ټول لغوه کړه");
        LinearLayout.LayoutParams cap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cap.topMargin = dp(4);
        card.addView(cancelAll, cap);
        cancelAll.setOnClickListener(v -> {
            Net.get().cancelTransfer();
            Toast.makeText(this, "ټول لغوه شول", Toast.LENGTH_SHORT).show();
        });

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(6), dp(6), dp(6), dp(14));
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        Net.get().addListener(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresher);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresher);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(refresher);
        Net.get().removeListener(this);
        super.onDestroy();
    }

    private void rebuild() {
        int op = Net.get().overallPercent();
        boolean anyActive = false;
        for (Net.Transfer t : Net.get().transfers) {
            if (t.active()) anyActive = true;
        }
        if (anyActive) {
            overallText.setText(String.format(Locale.US,
                    "ټولیز پرمختګ: %d%%   •   %.1f MB/s", op, Net.get().overallSpeedMBs()));
        } else {
            overallText.setText("هیڅ فعال انتقال نشته");
        }
        overallBar.setProgress(op);

        list.removeAllViews();

        int count = Net.get().transfers.size();
        if (count == 0) {
            TextView e = new TextView(this);
            e.setText("لا هیڅ فایل نه دی لېږل شوی");
            e.setTextSize(15);
            e.setTextColor(0xFF666666);
            e.setGravity(Gravity.CENTER);
            e.setPadding(0, dp(40), 0, 0);
            list.addView(e);
            return;
        }

        for (int i = count - 1; i >= 0; i--) {
            Net.Transfer t = Net.get().transfers.get(i);
            list.addView(row(t));
        }
    }

    private View row(final Net.Transfer t) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(12));
        r.setBackground(g);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.setMargins(dp(2), dp(4), dp(2), dp(4));
        r.setLayoutParams(rp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(top);

        String arrow = t.dir == Net.DIR_SEND ? "📤" : "📥";
        TextView name = new TextView(this);
        name.setText(arrow + " " + t.name);
        name.setTextSize(15);
        name.setTextColor(0xFF222222);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(2);
        top.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView pct = new TextView(this);
        pct.setText(t.percent() + "%");
        pct.setTextSize(15);
        pct.setTypeface(Typeface.DEFAULT_BOLD);
        pct.setTextColor(stateColor(t.state));
        top.addView(pct, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(t.percent());
        LinearLayout.LayoutParams pbp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        pbp.topMargin = dp(6);
        r.addView(pb, pbp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.HORIZONTAL);
        r.addView(info);

        String speed = (t.state == Net.ST_RUN)
                ? String.format(Locale.US, " • %.1f MB/s", t.speedMBs()) : "";
        TextView detail = new TextView(this);
        detail.setText(stateText(t.state) + " • " + human(t.done) + " / " + human(t.size)
                + speed
                + (t.peer.isEmpty() ? "" : " • " + t.peer));
        detail.setTextSize(12);
        detail.setTextColor(0xFF777777);
        info.addView(detail, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bl.topMargin = dp(4);
        r.addView(btns, bl);

        if (t.active()) {
            if (t.state == Net.ST_PAUSE) {
                btns.addView(smallBtn("▶ دوام", v ->
                        Net.get().resumeTransfer(t.id)));
            } else {
                btns.addView(smallBtn("⏸ وقفه", v ->
                        Net.get().pauseTransfer(t.id)));
            }
            btns.addView(smallBtn("✖ لغوه", v -> {
                Net.get().cancelTransfer(t.id);
                Toast.makeText(this, "لغوه غوښتل شو", Toast.LENGTH_SHORT).show();
            }));
        }

        return r;
    }

    private Button smallBtn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private int stateColor(int state) {
        if (state == Net.ST_DONE) return 0xFF2E7D32;
        if (state == Net.ST_FAIL) return 0xFFC62828;
        if (state == Net.ST_CANCEL) return 0xFF9E9E9E;
        if (state == Net.ST_PAUSE) return 0xFFEF6C00;
        return 0xFF1565C0;
    }

    private String stateText(int state) {
        if (state == Net.ST_QUEUED) return "په لیست کې";
        if (state == Net.ST_RUN) return "روانه دی";
        if (state == Net.ST_PAUSE) return "وقفه";
        if (state == Net.ST_DONE) return "بشپړ شو";
        if (state == Net.ST_FAIL) return "ناکام شو";
        return "لغو شو";
    }

    private static String human(long s) {
        if (s > 1073741824L) return String.format(Locale.US, "%.1f GB", s / 1073741824.0);
        if (s > 1048576) return String.format(Locale.US, "%.1f MB", s / 1048576.0);
        if (s > 1024) return (s / 1024) + " KB";
        return s + " B";
    }

    @Override
    public void onStatus(boolean connected, String peer) { }

    @Override
    public void onMessage(String text, boolean mine) { }

    @Override
    public void onProgress(String text) { }

    @Override
    public void onCall(String cmd) { }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
