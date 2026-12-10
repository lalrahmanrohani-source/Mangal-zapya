package com.rohani.offlineshare;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class ChatActivity extends Activity implements Net.Listener {

    private LinearLayout list;
    private ScrollView scroll;
    private TextView header;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0D47A1);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF1F4F9);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        header = new TextView(this);
        header.setTextSize(17);
        header.setTextColor(Color.WHITE);
        header.setBackgroundColor(0xFF1565C0);
        header.setPadding(dp(14), dp(12), dp(14), dp(12));
        root.addView(header);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        scroll = new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.WHITE);
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        final EditText input = new EditText(this);
        input.setHint("پیغام ولیکئ...");
        bar.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button send = new Button(this);
        send.setText("ولېږه");
        bar.addView(send);
        root.addView(bar);

        setContentView(root);

        send.setOnClickListener(v -> {
            String s = input.getText().toString().trim();
            if (s.isEmpty()) return;
            if (!Net.get().isConnected()) {
                Toast.makeText(this, "وصل نه یاست", Toast.LENGTH_SHORT).show();
                return;
            }
            Net.get().sendText(s);
            input.setText("");
        });

        for (Net.Msg m : Net.get().history) addBubble(m.text, m.mine);
        Net.get().addListener(this);
        onStatus(Net.get().isConnected(), Net.get().getPeer());
    }

    @Override
    protected void onResume() {
        super.onResume();
        Net.get().chatOpen = true;
    }

    @Override
    protected void onPause() {
        Net.get().chatOpen = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        Net.get().removeListener(this);
        super.onDestroy();
    }

    private void addBubble(String text, boolean mine) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setTextColor(mine ? Color.WHITE : 0xFF222222);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setMaxWidth(dp(280));
        GradientDrawable g = new GradientDrawable();
        g.setColor(mine ? 0xFF1565C0 : Color.WHITE);
        g.setCornerRadius(dp(14));
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = mine ? Gravity.START : Gravity.END;
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        list.addView(t, lp);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override
    public void onStatus(boolean connected, String peer) {
        header.setText(connected ? "💬 پیغامونه — " + peer : "💬 پیغامونه — وصل نه دی");
    }

    @Override
    public void onMessage(String text, boolean mine) {
        addBubble(text, mine);
    }

    @Override
    public void onProgress(String text) {
    }

    @Override
    public void onCall(String cmd) {
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
