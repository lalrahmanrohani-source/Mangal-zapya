package com.rohani.offlineshare;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class Net {

    public static final int PORT = 8988;
    private static final int T_TEXT = 1;
    private static final int T_FILE = 2;
    private static final int T_CALL = 3;
    private static final int T_PING = 4;

    private static final int CHUNK = 524288;
    private static final int SOCK_BUF = 2097152;

    public interface Listener {
        void onStatus(boolean connected, String peer);
        void onMessage(String text, boolean mine);
        void onProgress(String text);
        void onCall(String cmd);
    }

    public static class Msg {
        public final String text;
        public final boolean mine;
        Msg(String t, boolean m) { text = t; mine = m; }
    }

    private static final class Chunk {
        final byte[] data;
        int len;
        Chunk(byte[] d) { data = d; }
    }

    private static final Net INSTANCE = new Net();
    public static Net get() { return INSTANCE; }

    public final List<Msg> history = new ArrayList<>();
    public volatile boolean chatOpen = false;
    public volatile String lastProgress = "";

    public volatile boolean wantConnected = false;

    private volatile boolean cancelRequested = false;
    public volatile boolean transferring = false;
    public volatile boolean transferSending = false;
    public volatile String transferName = "";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService pinger = Executors.newSingleThreadScheduledExecutor();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ArrayBlockingQueue<byte[]> pool = new ArrayBlockingQueue<>(4);

    private Context app;
    private boolean started = false;
    private Socket socket;
    private volatile DataOutputStream out;
    private volatile boolean connected = false;
    private volatile String peer = "";
    private volatile String lastPeer = "";
    private volatile long lastAlive = 0;
    private volatile boolean reconnecting = false;

    public void addListener(Listener l) { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }
    public boolean isConnected() { return connected; }
    public String getPeer() { return peer; }

    // ---------- cancel ----------
    public void cancelTransfer() {
        if (!transferring) return;
        cancelRequested = true;
        if (!transferSending) {
            sender.execute(() -> {
                DataOutputStream o = out;
                if (o == null) return;
                try {
                    o.writeByte(T_CALL);
                    o.writeUTF("CANCELX");
                    o.flush();
                } catch (IOException ignored) { }
            });
        }
    }

    private byte[] takeBuf() {
        byte[] b = pool.poll();
        return b != null ? b : new byte[CHUNK];
    }

    private void retBuf(byte[] b) {
        if (b != null && b.length == CHUNK) pool.offer(b);
    }

    private boolean putChunk(ArrayBlockingQueue<Chunk> q, Chunk c, AtomicBoolean alive) {
        try {
            while (alive.get()) {
                if (q.offer(c, 200, TimeUnit.MILLISECONDS)) return true;
            }
        } catch (InterruptedException ignored) { }
        return false;
    }

    // ---------- server ----------
    public synchronized void start(Context c) {
        app = c.getApplicationContext();
        if (started) return;
        started = true;
        new Thread(() -> {
            try {
                ServerSocket ss = new ServerSocket();
                ss.setReuseAddress(true);
                try { ss.setReceiveBufferSize(SOCK_BUF); } catch (Exception ignored) { }
                ss.bind(new InetSocketAddress(PORT));
                while (true) {
                    Socket s = ss.accept();
                    try { attach(s); } catch (IOException e) { closeQuietly(s); }
                }
            } catch (IOException e) {
                progress("سرور پیل نه شو: " + e.getMessage());
            }
        }).start();

        pinger.scheduleAtFixedRate(() -> sender.execute(() -> {
            DataOutputStream o = out;
            if (o != null && connected && wantConnected) {
                try {
                    o.writeByte(T_PING);
                    o.flush();
                } catch (IOException ignored) { }
            }
        }), 5, 5, TimeUnit.SECONDS);
    }

    // ---------- client ----------
    public void connect(final String ip) {
        wantConnected = true;
        lastPeer = ip;
        progress("وصل کېږي...");
        new Thread(() -> {
            if (tryConnect(ip)) {
                progress("وصل شو ✅");
            } else {
                progress("وصل نه شو، بیا هڅېږي...");
                autoReconnect();
            }
        }).start();
    }

    private boolean tryConnect(String ip) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(ip, PORT), 3000);
            attach(s);
            return true;
        } catch (Exception e) {
            closeQuietly(s);
            return false;
        }
    }

    private void autoReconnect() {
        if (reconnecting) return;
        reconnecting = true;
        new Thread(() -> {
            while (wantConnected && !connected && !lastPeer.isEmpty()) {
                if (tryConnect(lastPeer)) {
                    progress("✅ بیا وصل شو");
                    break;
                }
                try { Thread.sleep(3000); } catch (InterruptedException ignored) { }
            }
            reconnecting = false;
        }).start();
    }

    public void disconnect() {
        wantConnected = false;
        new Thread(() -> {
            synchronized (Net.this) { closeQuietly(socket); }
            if (app != null) KeepService.stop(app);
            status(false, "");
        }).start();
    }

    private synchronized void attach(final Socket s) throws IOException {
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.setSoTimeout(15000);
        try { s.setSendBufferSize(SOCK_BUF); } catch (Exception ignored) { }
        try { s.setReceiveBufferSize(SOCK_BUF); } catch (Exception ignored) { }
        try { s.setPerformancePreferences(0, 1, 2); } catch (Exception ignored) { }
        DataOutputStream o = new DataOutputStream(
                new BufferedOutputStream(s.getOutputStream(), CHUNK));
        final DataInputStream in = new DataInputStream(
                new BufferedInputStream(s.getInputStream(), CHUNK));
        Socket old = socket;
        socket = s;
        out = o;
        closeQuietly(old);
        lastPeer = s.getInetAddress().getHostAddress();
        wantConnected = true;
        lastAlive = System.currentTimeMillis();
        if (app != null) KeepService.start(app);
        status(true, lastPeer);
        new Thread(() -> readLoop(s, in)).start();
    }

    private void readLoop(Socket s, DataInputStream in) {
        try {
            while (true) {
                int type;
                try {
                    type = in.readUnsignedByte();
                } catch (SocketTimeoutException ste) {
                    if (System.currentTimeMillis() - lastAlive > 20000) {
                        throw new IOException("dead");
                    }
                    continue;
                }
                lastAlive = System.currentTimeMillis();
                if (type == T_TEXT) {
                    int n = in.readInt();
                    if (n < 0 || n > 1000000) throw new IOException("bad length");
                    byte[] b = new byte[n];
                    in.readFully(b);
                    message(new String(b, StandardCharsets.UTF_8), false);
                } else if (type == T_FILE) {
                    receiveFile(in);
                } else if (type == T_CALL) {
                    final String cmd = in.readUTF();
                    if (cmd.equals("CANCELX")) {
                        if (transferring && transferSending) {
                            cancelRequested = true;
                        }
                        continue;
                    }
                    ui.post(() -> {
                        for (Listener l : listeners) l.onCall(cmd);
                    });
                } else if (type == T_PING) {
                    // keepalive
                } else {
                    throw new IOException("bad type");
                }
            }
        } catch (Exception ignored) {
        } finally {
            closeQuietly(s);
            synchronized (this) {
                if (socket == s) {
                    socket = null;
                    out = null;
                    status(false, "");
                    if (wantConnected && !lastPeer.isEmpty()) {
                        autoReconnect();
                    } else if (app != null) {
                        KeepService.stop(app);
                    }
                }
            }
        }
    }

    // ---------- send text ----------
    public void sendText(final String text) {
        sender.execute(() -> {
            DataOutputStream o = out;
            if (o == null) { progress("وصل نه یاست"); return; }
            try {
                byte[] b = text.getBytes(StandardCharsets.UTF_8);
                o.writeByte(T_TEXT);
                o.writeInt(b.length);
                o.write(b);
                o.flush();
                message(text, true);
            } catch (IOException e) {
                progress("پیغام ونه لېږل شو");
            }
        });
    }

    // ---------- call signaling ----------
    public void sendCall(final String cmd) {
        sender.execute(() -> {
            DataOutputStream o = out;
            if (o == null) return;
            try {
                o.writeByte(T_CALL);
                o.writeUTF(cmd);
                o.flush();
            } catch (IOException ignored) { }
        });
    }

    // ---------- send file from Uri ----------
    public void sendFile(final Uri uri) {
        sender.execute(() -> {
            DataOutputStream o = out;
            if (o == null) { progress("وصل نه یاست"); return; }

            String name = "file";
            long size = -1;
            try {
                Cursor c = app.getContentResolver().query(uri, null, null, null, null);
                if (c != null) {
                    try {
                        if (c.moveToFirst()) {
                            int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                            int si = c.getColumnIndex(OpenableColumns.SIZE);
                            if (ni >= 0 && c.getString(ni) != null) name = c.getString(ni);
                            if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                        }
                    } finally {
                        c.close();
                    }
                }
            } catch (Exception ignored) {
            }

            InputStream is = null;
            try {
                InputStream raw = app.getContentResolver().openInputStream(uri);
                if (raw == null) throw new IOException("open failed");
                is = new BufferedInputStream(raw, CHUNK);
                int st = streamFile(o, is, name, size);
                if (st == 1) {
                    progress("✅ ولېږل شو: " + name);
                    message("📤 " + name, true);
                } else if (st == 2) {
                    progress("⏹ لغو شو: " + name);
                } else {
                    progress("❌ ونه لېږل شو: " + name);
                }
            } catch (Exception e) {
                progress("❌ ونه لېږل شو: " + name);
            } finally {
                if (is != null) {
                    try { is.close(); } catch (IOException ignored) { }
                }
            }
        });
    }

    // ---------- send file from path (for APK) ----------
    public void sendPath(final String path, final String name) {
        sender.execute(() -> {
            DataOutputStream o = out;
            if (o == null) { progress("وصل نه یاست"); return; }
            File f = new File(path);
            long size = f.length();
            InputStream is = null;
            try {
                is = new BufferedInputStream(new FileInputStream(f), CHUNK);
                int st = streamFile(o, is, name, size);
                if (st == 1) {
                    progress("✅ ولېږل شو: " + name);
                    message("📤 " + name, true);
                } else if (st == 2) {
                    progress("⏹ لغو شو: " + name);
                } else {
                    progress("❌ ونه لېږل شو: " + name);
                }
            } catch (Exception e) {
                progress("❌ ونه لېږل شو: " + name);
            } finally {
                if (is != null) {
                    try { is.close(); } catch (IOException ignored) { }
                }
            }
        });
    }

    // ---------- stream sender: 1=ok, 0=fail, 2=cancel ----------
    private int streamFile(final DataOutputStream o, final InputStream is,
                           final String name, final long size) {
        cancelRequested = false;
        transferring = true;
        transferSending = true;
        transferName = name;
        boolean header = false;
        Thread reader = null;
        final AtomicBoolean alive = new AtomicBoolean(true);
        try {
            o.writeByte(T_FILE);
            o.writeUTF(name);
            o.writeLong(size);
            header = true;

            final ArrayBlockingQueue<Chunk> q = new ArrayBlockingQueue<>(3);
            reader = new Thread(() -> {
                try {
                    while (true) {
                        Chunk c = new Chunk(takeBuf());
                        int total = 0, n;
                        while (total < CHUNK
                                && (n = is.read(c.data, total, CHUNK - total)) != -1) {
                            if (n > 0) total += n;
                        }
                        if (total == 0) {
                            c.len = -1;
                            putChunk(q, c, alive);
                            return;
                        }
                        c.len = total;
                        if (!putChunk(q, c, alive)) return;
                        if (total < CHUNK) {
                            Chunk end = new Chunk(new byte[0]);
                            end.len = -1;
                            putChunk(q, end, alive);
                            return;
                        }
                    }
                } catch (Exception e) {
                    Chunk err = new Chunk(new byte[0]);
                    err.len = -2;
                    putChunk(q, err, alive);
                }
            });
            reader.start();

            long done = 0, last = 0;
            while (true) {
                if (cancelRequested) {
                    try { o.writeInt(-1); o.flush(); } catch (IOException ignored) { }
                    return 2;
                }
                Chunk c = q.take();
                int n = c.len;
                if (n == -1) {
                    retBuf(c.data);
                    o.writeInt(0);
                    o.flush();
                    return 1;
                }
                if (n == -2) {
                    retBuf(c.data);
                    o.writeInt(-1);
                    o.flush();
                    return 0;
                }
                o.writeInt(n);
                o.write(c.data, 0, n);
                retBuf(c.data);
                done += n;
                long now = System.currentTimeMillis();
                if (now - last > 300) {
                    last = now;
                    progress("⬆ " + name + "  " + pct(done, size));
                }
            }
        } catch (Exception e) {
            if (header) {
                try { o.writeInt(-1); o.flush(); } catch (IOException ignored) { }
            }
            return cancelRequested ? 2 : 0;
        } finally {
            alive.set(false);
            if (reader != null) reader.interrupt();
            transferring = false;
            transferName = "";
        }
    }

    // ---------- receive file -> Download folder ----------
    private void receiveFile(DataInputStream in) throws IOException {
        String name = in.readUTF().replaceAll("[\\\\/:*?\"<>|]", "_");
        long size = in.readLong();

        cancelRequested = false;
        transferring = true;
        transferSending = false;
        transferName = name;

        ContentResolver cr = app.getContentResolver();
        Uri uri = null;
        File file = null;
        OutputStream os = null;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                int dot = name.lastIndexOf('.');
                if (dot >= 0) {
                    String ext = name.substring(dot + 1).toLowerCase(Locale.US);
                    String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                    if (mime != null) v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                }
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                OutputStream raw = cr.openOutputStream(uri);
                if (raw != null) os = new BufferedOutputStream(raw, CHUNK);
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS);
                dir.mkdirs();
                file = new File(dir, name);
                int i = 1;
                while (file.exists()) file = new File(dir, "(" + (i++) + ") " + name);
                os = new BufferedOutputStream(new FileOutputStream(file), CHUNK);
            }
        } catch (Exception e) {
            os = null;
        }

        final OutputStream fos = os;
        final AtomicBoolean diskOk = new AtomicBoolean(os != null);
        final ArrayBlockingQueue<Chunk> q = new ArrayBlockingQueue<>(3);

        Thread writer = new Thread(() -> {
            try {
                while (true) {
                    Chunk c = q.take();
                    int n = c.len;
                    if (n <= 0) {
                        retBuf(c.data);
                        return;
                    }
                    if (diskOk.get() && fos != null) {
                        try {
                            fos.write(c.data, 0, n);
                        } catch (IOException e) {
                            diskOk.set(false);
                        }
                    }
                    retBuf(c.data);
                }
            } catch (InterruptedException ignored) { }
        });
        writer.start();

        boolean end = false;
        boolean cancelShown = false;
        long done = 0, last = 0;
        try {
            while (true) {
                int n = in.readInt();
                if (n == 0) { end = true; break; }
                if (n == -1) break;
                if (n < 0 || n > CHUNK) throw new IOException("bad chunk");
                Chunk c = new Chunk(takeBuf());
                in.readFully(c.data, 0, n);
                if (cancelRequested) {
                    if (!cancelShown) {
                        cancelShown = true;
                        progress("⏹ لغو کېږي...");
                    }
                    diskOk.set(false);
                    retBuf(c.data);
                    done += n;
                    continue;
                }
                c.len = n;
                try {
                    q.put(c);
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                done += n;
                long now = System.currentTimeMillis();
                if (now - last > 300) {
                    last = now;
                    progress("⬇ " + name + "  " + pct(done, size));
                }
            }
        } finally {
            try {
                Chunk stop = new Chunk(new byte[0]);
                stop.len = 0;
                q.put(stop);
            } catch (InterruptedException ignored) { }
            try { writer.join(5000); } catch (InterruptedException ignored) { }
            if (os != null) {
                try { os.close(); } catch (IOException ignored) { }
            }
            boolean ok = end && diskOk.get();
            try {
                if (ok) {
                    if (uri != null) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        cr.update(uri, v, null, null);
                    } else if (file != null) {
                        MediaScannerConnection.scanFile(app,
                                new String[]{file.getAbsolutePath()}, null, null);
                    }
                    progress("✅ ترلاسه شو او په Download کې ثبت شو: " + name);
                    message("📥 " + name, false);
                } else {
                    if (uri != null) cr.delete(uri, null, null);
                    if (file != null) file.delete();
                    if (cancelRequested) {
                        progress("⏹ فایل لغو شو: " + name);
                    } else {
                        progress("❌ فایل بشپړ نه شو: " + name);
                    }
                }
            } catch (Exception ignored) {
            }
            transferring = false;
            transferName = "";
        }
    }

    // ---------- helpers ----------
    private static String pct(long done, long size) {
        if (size > 0) return (done * 100 / size) + "%";
        return (done / 1024) + " KB";
    }

    private void status(final boolean c, final String p) {
        connected = c;
        peer = p;
        ui.post(() -> {
            for (Listener l : listeners) l.onStatus(c, p);
        });
    }

    private void message(final String t, final boolean mine) {
        ui.post(() -> {
            history.add(new Msg(t, mine));
            for (Listener l : listeners) l.onMessage(t, mine);
        });
    }

    private void progress(final String t) {
        lastProgress = t;
        ui.post(() -> {
            for (Listener l : listeners) l.onProgress(t);
        });
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    public static String localIp() {
        String fallback = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName().toLowerCase(Locale.US);
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        if (n.contains("wlan") || n.contains("ap")) return a.getHostAddress();
                        if (fallback == null) fallback = a.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallback == null ? "پیدا نه شو" : fallback;
    }
}
