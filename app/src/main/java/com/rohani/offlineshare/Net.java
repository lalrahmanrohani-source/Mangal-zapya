package com.rohani.offlineshare;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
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
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class Net {

    public static final int PORT = 8988;
    private static final int T_TEXT = 1;
    private static final int T_FILE = 2;
    private static final int T_CALL = 3;
    private static final int T_PING = 4;
    private static final int T_CTRL = 5;

    private static final int CHUNK = 1048576;
    private static final int SOCK_BUF = 8388608;
    private static final int PIPE = 4;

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

    // ---------- transfer model ----------
    public static final int DIR_SEND = 1;
    public static final int DIR_RECV = 2;

    public static final int ST_QUEUED = 0;
    public static final int ST_RUN = 1;
    public static final int ST_PAUSE = 2;
    public static final int ST_DONE = 3;
    public static final int ST_FAIL = 4;
    public static final int ST_CANCEL = 5;

    public static class Transfer {
        public final long id;
        public final int dir;
        public final String name;
        public final long size;
        public final String peer;
        public volatile long done = 0;
        public volatile int state = ST_QUEUED;
        public volatile boolean pauseReq = false;
        public volatile boolean cancelReq = false;
        public volatile long startTime = 0;

        Transfer(long id, int dir, String name, long size, String peer) {
            this.id = id;
            this.dir = dir;
            this.name = name;
            this.size = size;
            this.peer = peer;
        }

        public int percent() {
            if (size <= 0) return 0;
            int p = (int) (done * 100 / size);
            return Math.min(p, 100);
        }

        public double speedMBs() {
            long el = System.currentTimeMillis() - startTime;
            if (el < 500 || done <= 0) return 0;
            return done / 1048576.0 / (el / 1000.0);
        }

        public boolean active() {
            return state == ST_QUEUED || state == ST_RUN || state == ST_PAUSE;
        }
    }

    private static final class Chunk {
        final byte[] data;
        int len;
        Chunk(byte[] d) { data = d; }
    }

    private static final class Peer {
        final String ip;
        Socket sock;
        DataInputStream in;
        DataOutputStream out;
        final ExecutorService sendExec = Executors.newSingleThreadExecutor();

        Peer(String ip) { this.ip = ip; }
    }

    private static final Net INSTANCE = new Net();
    public static Net get() { return INSTANCE; }

    public final List<Msg> history = new ArrayList<>();
    public final List<Transfer> transfers = new CopyOnWriteArrayList<>();
    public volatile boolean chatOpen = false;
    public volatile String lastProgress = "";

    public volatile boolean wantConnected = false;
    public volatile boolean transferring = false;
    public volatile boolean transferSending = false;
    public volatile String transferName = "";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService pinger = Executors.newSingleThreadScheduledExecutor();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Map<String, Peer> peers = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong(1);
    private final ArrayBlockingQueue<byte[]> pool = new ArrayBlockingQueue<>(8);

    private Context app;
    private boolean started = false;
    private volatile String peer = "";
    private volatile String lastPeer = "";
    private volatile boolean reconnecting = false;
    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock screenLock;

    public void addListener(Listener l) { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }
    public boolean isConnected() { return !peers.isEmpty(); }
    public int peerCount() { return peers.size(); }
    public String getPeer() { return peer; }

    public int overallPercent() {
        long sz = 0, dn = 0;
        for (Transfer t : transfers) {
            if (t.active()) {
                sz += t.size;
                dn += t.done;
            }
        }
        if (sz <= 0) return 0;
        return (int) Math.min(dn * 100 / sz, 100);
    }

    public double overallSpeedMBs() {
        double s = 0;
        for (Transfer t : transfers) {
            if (t.state == ST_RUN) s += t.speedMBs();
        }
        return s;
    }

    // ---------- buffer pool ----------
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

    // ---------- locks ----------
    private void acquireWifiLock() {
        if (wifiLock != null || app == null) return;
        try {
            WifiManager wm = (WifiManager) app.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return;
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = WifiManager.WIFI_MODE_FULL_LOW_LATENCY;
            } else if (Build.VERSION.SDK_INT >= 12) {
                mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            } else {
                mode = WifiManager.WIFI_MODE_FULL;
            }
            wifiLock = wm.createWifiLock(mode, "mz:wifi");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        } catch (Exception ignored) { }
    }

    private void releaseWifiLock() {
        if (wifiLock != null) {
            try { wifiLock.release(); } catch (Exception ignored) { }
            wifiLock = null;
        }
    }

    private void holdScreen() {
        if (screenLock != null || app == null) return;
        try {
            PowerManager pm = (PowerManager) app.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            screenLock = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                    | PowerManager.ON_AFTER_RELEASE, "mz:screen");
            screenLock.acquire(10 * 60 * 1000L);
        } catch (Exception ignored) { }
    }

    private void releaseScreen() {
        if (screenLock != null) {
            try { screenLock.release(); } catch (Exception ignored) { }
            screenLock = null;
        }
    }

    // ---------- user controls ----------
    public void cancelTransfer(long id) {
        for (Transfer t : transfers) {
            if (t.id != id || !t.active()) continue;
            t.cancelReq = true;
            if (t.dir == DIR_RECV) sendCtrl(t.peer, "CANCEL", t.id);
        }
    }

    public void pauseTransfer(long id) {
        for (Transfer t : transfers) {
            if (t.id != id || !t.active()) continue;
            if (t.state == ST_PAUSE) continue;
            if (t.dir == DIR_SEND) {
                t.pauseReq = true;
            } else {
                sendCtrl(t.peer, "PAUSE", t.id);
            }
            t.state = ST_PAUSE;
            fireProgress();
        }
    }

    public void resumeTransfer(long id) {
        for (Transfer t : transfers) {
            if (t.id != id || t.state != ST_PAUSE) continue;
            if (t.dir == DIR_SEND) {
                t.pauseReq = false;
            } else {
                sendCtrl(t.peer, "RESUME", t.id);
            }
            t.state = ST_RUN;
            fireProgress();
        }
    }

    public void cancelTransfer() {
        for (Transfer t : transfers) {
            if (t.active()) cancelTransfer(t.id);
        }
    }

    private void sendCtrl(String ip, String cmd, long id) {
        Peer p = peers.get(ip);
        if (p == null || p.out == null) return;
        p.sendExec.execute(() -> {
            try {
                p.out.writeByte(T_CTRL);
                p.out.writeUTF(cmd);
                p.out.writeLong(id);
                p.out.flush();
            } catch (IOException ignored) { }
        });
    }

    private void applyCtrl(String cmd, long id) {
        for (Transfer t : transfers) {
            if (t.id != id) continue;
            if (cmd.equals("PAUSE") && t.dir == DIR_SEND && t.state == ST_RUN) {
                t.pauseReq = true;
                t.state = ST_PAUSE;
            } else if (cmd.equals("RESUME") && t.dir == DIR_SEND && t.state == ST_PAUSE) {
                t.pauseReq = false;
                t.state = ST_RUN;
            } else if (cmd.equals("CANCEL") && t.active()) {
                t.cancelReq = true;
            }
        }
        fireProgress();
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
                    try { addPeer(s); } catch (IOException e) { closeQuietly(s); }
                }
            } catch (IOException e) {
                progress("سرور پیل نه شو: " + e.getMessage());
            }
        }).start();

        pinger.scheduleAtFixedRate(() -> {
            for (Peer p : peers.values()) {
                p.sendExec.execute(() -> {
                    try {
                        if (p.out != null) {
                            p.out.writeByte(T_PING);
                            p.out.flush();
                        }
                    } catch (IOException ignored) { }
                });
            }
        }, 5, 5, TimeUnit.SECONDS);
    }

    // ---------- connect ----------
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
            s.connect(new InetSocketAddress(ip, PORT), 2000);
            addPeer(s);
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
            while (wantConnected && peers.isEmpty() && !lastPeer.isEmpty()) {
                if (tryConnect(lastPeer)) {
                    progress("✅ بیا وصل شو");
                    break;
                }
                try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
            }
            reconnecting = false;
        }).start();
    }

    public void disconnect() {
        wantConnected = false;
        for (Peer p : new ArrayList<>(peers.values())) {
            removePeer(p);
        }
        if (app != null) KeepService.stop(app);
        releaseWifiLock();
        releaseScreen();
        peer = "";
        status(false, "");
    }

    private void addPeer(Socket s) throws IOException {
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.setSoTimeout(15000);
        try { s.setSendBufferSize(SOCK_BUF); } catch (Exception ignored) { }
        try { s.setReceiveBufferSize(SOCK_BUF); } catch (Exception ignored) { }
        try { s.setPerformancePreferences(0, 1, 2); } catch (Exception ignored) { }

        final String ip = s.getInetAddress().getHostAddress();
        Peer old = peers.get(ip);
        if (old != null) removePeer(old);

        final Peer p = new Peer(ip);
        p.sock = s;
        p.out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), CHUNK));
        p.in = new DataInputStream(new BufferedInputStream(s.getInputStream(), CHUNK));
        peers.put(ip, p);
        lastPeer = ip;
        wantConnected = true;
        peer = ip;
        acquireWifiLock();
        if (app != null) KeepService.start(app);
        status(true, ip);
        new Thread(() -> readLoop(p)).start();
    }

    private void removePeer(Peer p) {
        peers.remove(p.ip, p);
        closeQuietly(p.sock);
        try { p.sendExec.shutdownNow(); } catch (Exception ignored) { }
        if (peers.isEmpty()) {
            status(false, "");
            releaseWifiLock();
            releaseScreen();
            if (wantConnected && !p.ip.isEmpty()) {
                lastPeer = p.ip;
                autoReconnect();
            } else if (app != null) {
                KeepService.stop(app);
            }
        }
    }

    private void readLoop(Peer p) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        try {
            long lastAlive = System.currentTimeMillis();
            while (true) {
                int type;
                try {
                    type = p.in.readUnsignedByte();
                } catch (SocketTimeoutException ste) {
                    if (System.currentTimeMillis() - lastAlive > 20000) {
                        throw new IOException("dead");
                    }
                    continue;
                }
                lastAlive = System.currentTimeMillis();
                if (type == T_TEXT) {
                    int n = p.in.readInt();
                    if (n < 0 || n > 1000000) throw new IOException("bad length");
                    byte[] b = new byte[n];
                    p.in.readFully(b);
                    message(new String(b, StandardCharsets.UTF_8), false);
                } else if (type == T_FILE) {
                    receiveFile(p, p.in);
                } else if (type == T_CALL) {
                    final String cmd = p.in.readUTF();
                    if (cmd.startsWith("RING:")) peer = p.ip;
                    ui.post(() -> {
                        for (Listener l : listeners) l.onCall(cmd);
                    });
                } else if (type == T_CTRL) {
                    applyCtrl(p.in.readUTF(), p.in.readLong());
                } else if (type == T_PING) {
                    // keepalive
                } else {
                    throw new IOException("bad type");
                }
            }
        } catch (Exception ignored) {
        } finally {
            removePeer(p);
        }
    }

    // ---------- send text / call ----------
    public void sendText(final String text) {
        if (peers.isEmpty()) { progress("وصل نه یاست"); return; }
        for (Peer p : peers.values()) {
            p.sendExec.execute(() -> {
                try {
                    byte[] b = text.getBytes(StandardCharsets.UTF_8);
                    p.out.writeByte(T_TEXT);
                    p.out.writeInt(b.length);
                    p.out.write(b);
                    p.out.flush();
                } catch (IOException ignored) { }
            });
        }
        message(text, true);
    }

    public void sendCall(final String cmd) {
        for (Peer p : peers.values()) {
            p.sendExec.execute(() -> {
                try {
                    p.out.writeByte(T_CALL);
                    p.out.writeUTF(cmd);
                    p.out.flush();
                } catch (IOException ignored) { }
            });
        }
    }

    // ---------- send file ----------
    public void sendFile(final Uri uri) {
        if (peers.isEmpty()) { progress("وصل نه یاست"); return; }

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

        final String nm = name;
        final long sz = size;
        for (Peer p : peers.values()) {
            p.sendExec.execute(() -> sendOne(p, nm, sz, () -> {
                InputStream raw = app.getContentResolver().openInputStream(uri);
                return raw == null ? null : new BufferedInputStream(raw, CHUNK);
            }));
        }
    }

    public void sendPath(final String path, final String name) {
        if (peers.isEmpty()) { progress("وصل نه یاست"); return; }
        File f = new File(path);
        final long sz = f.length();
        final String nm = name;
        for (Peer p : peers.values()) {
            p.sendExec.execute(() -> sendOne(p, nm, sz, () ->
                    new BufferedInputStream(new FileInputStream(path), CHUNK)));
        }
    }

    private interface Opener {
        InputStream open() throws IOException;
    }

    // ---------- pipelined sender ----------
    private void sendOne(Peer p, String name, long size, Opener opener) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        Transfer t = new Transfer(ids.getAndIncrement(), DIR_SEND, name, size, p.ip);
        transfers.add(t);
        if (!peers.containsKey(p.ip)) {
            t.state = ST_CANCEL;
            fireProgress();
            return;
        }
        t.state = ST_RUN;
        t.startTime = System.currentTimeMillis();
        holdScreen();
        fireProgress();

        InputStream is = null;
        Thread reader = null;
        final AtomicBoolean alive = new AtomicBoolean(true);
        try {
            is = opener.open();
            if (is == null) throw new IOException("open failed");

            p.out.writeByte(T_FILE);
            p.out.writeLong(t.id);
            p.out.writeUTF(name);
            p.out.writeLong(size);
            p.out.flush();

            final ArrayBlockingQueue<Chunk> q = new ArrayBlockingQueue<>(PIPE);
            final InputStream fis = is;
            reader = new Thread(() -> {
                android.os.Process.setThreadPriority(
                        android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
                try {
                    while (true) {
                        Chunk c = new Chunk(takeBuf());
                        int total = 0, n;
                        while (total < CHUNK
                                && (n = fis.read(c.data, total, CHUNK - total)) != -1) {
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

            long last = 0;
            while (true) {
                if (t.cancelReq) {
                    alive.set(false);
                    try { p.out.writeInt(-1); p.out.flush(); } catch (IOException ignored) { }
                    t.state = ST_CANCEL;
                    progress("⏹ لغو شو: " + name);
                    return;
                }
                if (t.pauseReq) {
                    t.state = ST_PAUSE;
                    fireProgress();
                    try { Thread.sleep(200); } catch (InterruptedException ignored) { }
                    continue;
                }
                if (t.state == ST_PAUSE) t.state = ST_RUN;

                Chunk c = q.poll(500, TimeUnit.MILLISECONDS);
                if (c == null) continue;

                int n = c.len;
                if (n == -1) {
                    retBuf(c.data);
                    p.out.writeInt(0);
                    p.out.flush();
                    t.done = Math.max(t.done, size > 0 ? size : t.done);
                    t.state = ST_DONE;
                    progress("✅ ولېږل شو: " + name);
                    message("📤 " + name, true);
                    return;
                }
                if (n == -2) {
                    retBuf(c.data);
                    throw new IOException("read error");
                }
                p.out.writeInt(n);
                p.out.write(c.data, 0, n);
                retBuf(c.data);
                t.done += n;
                long now = System.currentTimeMillis();
                if (now - last > 500) {
                    last = now;
                    progress("⬆ " + name + "  " + t.percent() + "%  "
                            + String.format(Locale.US, "%.1f MB/s", t.speedMBs()));
                }
            }
        } catch (Exception e) {
            try { p.out.writeInt(-1); p.out.flush(); } catch (IOException ignored) { }
            if (t.cancelReq) {
                t.state = ST_CANCEL;
                progress("⏹ لغو شو: " + name);
            } else {
                t.state = ST_FAIL;
                progress("❌ ونه لېږل شو: " + name);
            }
        } finally {
            alive.set(false);
            if (reader != null) reader.interrupt();
            if (is != null) {
                try { is.close(); } catch (IOException ignored) { }
            }
            fireProgress();
        }
    }

    // ---------- pipelined receive ----------
    private void receiveFile(Peer p, DataInputStream in) throws IOException {
        long id = in.readLong();
        String name = in.readUTF().replaceAll("[\\\\/:*?\"<>|]", "_");
        long size = in.readLong();

        Transfer t = new Transfer(id, DIR_RECV, name, size, p.ip);
        t.state = ST_RUN;
        t.startTime = System.currentTimeMillis();
        transfers.add(t);
        holdScreen();
        fireProgress();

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
        final ArrayBlockingQueue<Chunk> q = new ArrayBlockingQueue<>(PIPE);

        Thread writer = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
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
        boolean canceled = false;
        long last = 0;
        try {
            while (true) {
                int n = in.readInt();
                if (n == 0) { end = true; break; }
                if (n == -1) { canceled = true; break; }
                if (n < 0 || n > CHUNK) throw new IOException("bad chunk");
                Chunk c = new Chunk(takeBuf());
                in.readFully(c.data, 0, n);
                t.done += n;
                if (t.cancelReq && !canceled) {
                    canceled = true;
                    diskOk.set(false);
                }
                if (canceled) {
                    retBuf(c.data);
                    continue;
                }
                c.len = n;
                try {
                    q.put(c);
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                long now = System.currentTimeMillis();
                if (now - last > 500) {
                    last = now;
                    progress("⬇ " + name + "  " + t.percent() + "%  "
                            + String.format(Locale.US, "%.1f MB/s", t.speedMBs()));
                }
            }
        } finally {
            try {
                Chunk stop = new Chunk(new byte[0]);
                stop.len = 0;
                q.put(stop);
            } catch (InterruptedException ignored) { }
            try { writer.join(5000); } catch (InterruptedException ignored) { }
            if (fos != null) {
                try { fos.close(); } catch (IOException ignored) { }
            }
            boolean ok = end && diskOk.get() && !canceled;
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
                    t.state = ST_DONE;
                    progress("✅ ترلاسه شو: " + name);
                    message("📥 " + name, false);
                } else {
                    if (uri != null) cr.delete(uri, null, null);
                    if (file != null) file.delete();
                    if (canceled || t.cancelReq) {
                        t.state = ST_CANCEL;
                        progress("⏹ لغو شو: " + name);
                    } else {
                        t.state = ST_FAIL;
                        progress("❌ بشپړ نه شو: " + name);
                    }
                }
            } catch (Exception ignored) {
            }
            fireProgress();
        }
    }

    // ---------- helpers ----------
    private void status(final boolean c, final String p) {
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

    private void fireProgress() {
        progress(lastProgress);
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
