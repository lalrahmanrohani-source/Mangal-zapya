package com.rohani.offlineshare;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class CallActivity extends Activity implements Net.Listener {

    public static CallActivity active = null;
    private static final int MEDIA_PORT = 8990;

    private String mode = "voice";
    private boolean caller = true;
    private TextView status;
    private ImageView remote;
    private volatile boolean on = false;
    private volatile boolean answered = false;
    private long lastFrame = 0;
    private final Object lock = new Object();
    private final Handler ui = new Handler();

    private ServerSocket server;
    private Socket sock;
    private DataInputStream in;
    private DataOutputStream out;
    private AudioRecord rec;
    private AudioTrack track;
    private Camera camera;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        active = this;
        getWindow().setStatusBarColor(0xFF0D47A1);
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = "voice";
        caller = !getIntent().getBooleanExtra("callee", false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        remote = new ImageView(this);
        root.addView(remote, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (mode.equals("video")) {
            SurfaceView local = new SurfaceView(this);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(110), dp(150));
            lp.gravity = Gravity.TOP | Gravity.END;
            lp.topMargin = dp(56);
            lp.rightMargin = dp(14);
            root.addView(local, lp);
            local.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder h) { openCamera(h); }
                @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
                @Override public void surfaceDestroyed(SurfaceHolder h) { closeCamera(); }
            });
        }

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(18);
        status.setPadding(dp(16), dp(40), dp(16), 0);
        status.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(status);

        Button end = new Button(this);
        end.setText("کال بند کړه");
        end.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFC62828);
        g.setCornerRadius(dp(40));
        end.setBackground(g);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(210), dp(56));
        bp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        bp.bottomMargin = dp(44);
        root.addView(end, bp);
        end.setOnClickListener(v -> {
            Net.get().sendCall("END");
            finishCall("کال پای ته ورسېد");
        });

        setContentView(root);
        Net.get().addListener(this);
        start();
    }

    private void start() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO,
                    android.Manifest.permission.CAMERA}, 7);
            return;
        }
        begin();
    }

    @Override
    public void onRequestPermissionsResult(int r, String[] p, int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) begin();
        else { toast("د مایکروفون اجازه اړینه ده"); finish(); }
    }

    private void begin() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        am.setSpeakerphoneOn(true);
        am.setMode(AudioManager.MODE_IN_COMMUNICATION);

        if (caller) {
            status.setText(mode.equals("video") ? "🎥 ویډیو کال کېږي..." : "📞 غږیز کال کېږي...");
            new Thread(() -> {
                try {
                    server = new ServerSocket();
                    server.setReuseAddress(true);
                    server.bind(new InetSocketAddress(MEDIA_PORT));
                    attach(server.accept());
                } catch (Exception e) {
                    finishCall("کال ونه شو");
                }
            }).start();
            Net.get().sendCall("RING:" + mode);
            ui.postDelayed(() -> { if (!answered) finishCall("ځواب ورنه شو"); }, 45000);
        } else {
            status.setText("وصل کېږي...");
            Net.get().sendCall("ACCEPT");
            new Thread(() -> {
                String ip = Net.get().getPeer();
                for (int i = 0; i < 10 && !on; i++) {
                    try {
                        Socket s = new Socket();
                        s.connect(new InetSocketAddress(ip, MEDIA_PORT), 3000);
                        attach(s);
                        return;
                    } catch (Exception e) {
                        try { Thread.sleep(400); } catch (InterruptedException ignored) { }
                    }
                }
                finishCall("وصل نه شو");
            }).start();
        }
    }

    private void attach(Socket s) throws IOException {
        s.setTcpNoDelay(true);
        in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 32768));
        out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 32768));
        sock = s;
        answered = true;
        on = true;
        ui.post(() -> status.setText("✅ متصل"));
        startAudio();
        receive();
    }

    private void receive() {
        new Thread(() -> {
            try {
                while (on) {
                    int t = in.readUnsignedByte();
                    int n = in.readInt();
                    if (n <= 0 || n > 400000) throw new IOException("bad");
                    byte[] b = new byte[n];
                    in.readFully(b);
                    if (t == 1) {
                        if (track != null) track.write(b, 0, n);
                    } else if (t == 2) {
                        final Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, n);
                        if (bmp != null) ui.post(() -> remote.setImageBitmap(bmp));
                    }
                }
            } catch (Exception ignored) {
            } finally {
                finishCall("کال پای ته ورسېد");
            }
        }).start();
    }

    private void startAudio() {
        int sr = 16000;
        int minR = AudioRecord.getMinBufferSize(sr,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sr,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minR * 2, 2560));
        int minT = AudioTrack.getMinBufferSize(sr,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        track = new AudioTrack(AudioManager.STREAM_VOICE_CALL, sr,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minT * 2, 5120), AudioTrack.MODE_STREAM);
        track.play();
        rec.startRecording();

        new Thread(() -> {
            byte[] buf = new byte[1280];
            try {
                while (on) {
                    int n = rec.read(buf, 0, buf.length);
                    if (n > 0) {
                        synchronized (lock) {
                            out.writeByte(1);
                            out.writeInt(n);
                            out.write(buf, 0, n);
                            out.flush();
                        }
                    }
                }
            } catch (Exception ignored) { }
        }).start();
    }

    private void openCamera(SurfaceHolder h) {
        new Thread(() -> {
            try {
                camera = Camera.open();
                Camera.Parameters p = camera.getParameters();
                p.setPreviewSize(320, 240);
                camera.setParameters(p);
                camera.setPreviewDisplay(h);
                camera.setPreviewCallback((data, c) -> {
                    long now = System.currentTimeMillis();
                    if (now - lastFrame < 200) return;
                    lastFrame = now;
                    try {
                        YuvImage yuv = new YuvImage(data, ImageFormat.NV21, 320, 240, null);
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        yuv.compressToJpeg(new Rect(0, 0, 320, 240), 35, bo);
                        byte[] j = bo.toByteArray();
                        synchronized (lock) {
                            if (out != null) {
                                out.writeByte(2);
                                out.writeInt(j.length);
                                out.write(j);
                                out.flush();
                            }
                        }
                    } catch (Exception ignored) { }
                });
                camera.startPreview();
            } catch (Exception ignored) { }
        }).start();
    }

    private void closeCamera() {
        if (camera != null) {
            try { camera.stopPreview(); } catch (Exception ignored) { }
            try { camera.release(); } catch (Exception ignored) { }
            camera = null;
        }
    }

    private void finishCall(final String reason) {
        on = false;
        runOnUiThread(() -> {
            try { if (rec != null) { rec.stop(); rec.release(); rec = null; } } catch (Exception ignored) { }
            try { if (track != null) { track.stop(); track.release(); track = null; } } catch (Exception ignored) { }
            closeCamera();
            try { if (sock != null) sock.close(); } catch (Exception ignored) { }
            try { if (server != null) server.close(); } catch (Exception ignored) { }
            if (reason != null) toast(reason);
            finish();
        });
    }

    @Override
    public void onBackPressed() {
        Net.get().sendCall("END");
        finishCall("کال پای ته ورسېد");
    }

    @Override
    protected void onDestroy() {
        on = false;
        active = null;
        Net.get().removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onStatus(boolean connected, String peer) { }

    @Override
    public void onMessage(String text, boolean mine) { }

    @Override
    public void onProgress(String text) { }

    @Override
    public void onCall(String cmd) {
        if (cmd.equals("REJECT")) finishCall("کال رد شو");
        else if (cmd.equals("BUSY")) finishCall("بل موبایل په کال کې دی");
        else if (cmd.equals("END")) finishCall("کال پای ته ورسېد");
        else if (cmd.equals("ACCEPT")) ui.post(() -> status.setText("وصل کېږي..."));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
