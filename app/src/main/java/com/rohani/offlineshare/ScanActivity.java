package com.rohani.offlineshare;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Vibrator;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class ScanActivity extends Activity {

    public static final String RESULT = "scan_result";

    private Camera camera;
    private SurfaceHolder holder;
    private volatile boolean done = false;
    private boolean granted = false;
    private long lastDecode = 0;

    private final QRCodeReader reader = new QRCodeReader();
    private final Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0D47A1);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        SurfaceView sv = new SurfaceView(this);
        root.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder h) {
                holder = h;
                tryStart();
            }

            @Override
            public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }

            @Override
            public void surfaceDestroyed(SurfaceHolder h) {
                holder = null;
                stopCamera();
            }
        });

        TextView tv = new TextView(this);
        tv.setText("د بل موبایل QR کوډ سکن کړئ");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(17);
        tv.setPadding(dp(20), dp(48), dp(20), 0);
        tv.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        root.addView(tv);

        setContentView(root);

        if (checkSelfPermission(android.Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            granted = true;
            tryStart();
        } else {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 9);
        }
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) {
            granted = true;
            tryStart();
        } else {
            Toast.makeText(this, "د کیمرې اجازه اړینه ده", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void tryStart() {
        if (!granted || holder == null || camera != null) return;
        try {
            camera = Camera.open();
            Camera.Parameters p = camera.getParameters();
            List<Camera.Size> sizes = p.getSupportedPreviewSizes();
            if (sizes != null && !sizes.isEmpty()) {
                Camera.Size best = sizes.get(0);
                for (Camera.Size s : sizes) {
                    if (s.width <= 800 && s.width > best.width) best = s;
                }
                p.setPreviewSize(best.width, best.height);
            }
            camera.setParameters(p);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback(new Camera.PreviewCallback() {
                @Override
                public void onPreviewFrame(byte[] data, Camera c) {
                    frame(data, c);
                }
            });
            camera.startPreview();
        } catch (Exception e) {
            Toast.makeText(this, "کیمره پرانېستل نه شوه", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void frame(byte[] data, Camera c) {
        if (done) return;
        long now = System.currentTimeMillis();
        if (now - lastDecode < 150) return;
        lastDecode = now;
        try {
            Camera.Size s = c.getParameters().getPreviewSize();
            PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(
                    data, s.width, s.height, 0, 0, s.width, s.height, false);
            BinaryBitmap bb = new BinaryBitmap(new HybridBinarizer(src));
            Result r = reader.decode(bb, hints);
            success(r.getText());
        } catch (ReaderException ignored) {
        } catch (Exception ignored) {
        }
    }

    private void success(String text) {
        if (done) return;
        done = true;
        try {
            ((Vibrator) getSystemService(Context.VIBRATOR_SERVICE)).vibrate(80);
        } catch (Exception ignored) { }
        Intent i = new Intent();
        i.putExtra(RESULT, text);
        setResult(RESULT_OK, i);
        finish();
    }

    private void stopCamera() {
        if (camera != null) {
            try { camera.setPreviewCallback(null); } catch (Exception ignored) { }
            try { camera.stopPreview(); } catch (Exception ignored) { }
            try { camera.release(); } catch (Exception ignored) { }
            camera = null;
        }
    }

    @Override
    protected void onDestroy() {
        stopCamera();
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
