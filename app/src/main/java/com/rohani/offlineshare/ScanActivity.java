package com.rohani.offlineshare;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Vibrator;
import android.view.Gravity;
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
    private SurfaceView surface;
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

        surface = new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        surface.getHolder().addCallback(new SurfaceHolder.Callback() {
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
        tv.setGravity(Gravity.CENTER_HORIZONTAL);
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

    // اصلي شاته کمره ټاکل کېږي
    private Camera openMainCamera() {
        int n = Camera.getNumberOfCameras();
        Camera.CameraInfo info = new Camera.CameraInfo();
        int id = -1;
        for (int i = 0; i < n; i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                id = i;
                break;
            }
        }
        if (id < 0) id = 0;
        try {
            return Camera.open(id);
        } catch (Exception e) {
            return null;
        }
    }

    // مناسبه اندازه ټاکل کېږي
    private Camera.Size chooseSize(List<Camera.Size> sizes) {
        Camera.Size best = null;
        if (sizes != null) {
            for (Camera.Size s : sizes) {
                if (s.width <= 1280) {
                    if (best == null || s.width > best.width) best = s;
                }
            }
            if (best == null) best = sizes.get(0);
        }
        return best;
    }

    // د انځور تناسب له سکرین سره سمېږي چې ګډوډ نه ښکاري
    private void fitSurface(Camera.Size size) {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = sw * size.width / size.height;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(sw, sh);
        lp.gravity = Gravity.CENTER;
        surface.setLayoutParams(lp);
    }

    private void tryStart() {
        if (!granted || holder == null || camera != null) return;
        camera = openMainCamera();
        if (camera == null) {
            Toast.makeText(this, "کیمره پرانېستل نه شوه", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        try {
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = chooseSize(p.getSupportedPreviewSizes());
            if (best != null) p.setPreviewSize(best.width, best.height);
            if (p.getSupportedFocusModes() != null
                    && p.getSupportedFocusModes().contains(
                            Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            }
            camera.setParameters(p);
            camera.setDisplayOrientation(90);
            if (best != null) fitSurface(best);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback(new Camera.PreviewCallback() {
                @Override
                public void onPreviewFrame(byte[] data, Camera c) {
                    frame(data, c);
                }
            });
            camera.startPreview();
        } catch (Exception e) {
            stopCamera();
            Toast.makeText(this, "کیمره پرانېستل نه شوه", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void frame(byte[] data, Camera c) {
        if (done) return;
        long now = System.currentTimeMillis();
        if (now - lastDecode < 120) return;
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
