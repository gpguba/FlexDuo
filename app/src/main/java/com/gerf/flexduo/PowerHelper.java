package com.gerf.flexduo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

/**
 * Built-in replacement for Shizuku. Pairs with the phone's own Wireless debugging, connects to it,
 * and starts {@link Helper} with app_process so FlexDuo gets ADB-level input and window control.
 * The helper keeps running until the phone restarts, even with Wireless debugging switched off.
 */
final class PowerHelper {
    interface Done {
        void on(String result);
    }

    private static final String CHANNEL = "helper";
    private static final int NOTIF_ID = 42;
    static final String REPLY_KEY = "code";

    private static final ExecutorService SETUP = Executors.newSingleThreadExecutor();
    private static final ExecutorService LINK = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile Socket sock;
    private static volatile DataOutputStream out;
    private static volatile DataInputStream in;
    private static volatile String status = "Not set up";
    private static volatile boolean busy;

    private static AdbMdns pairMdns;
    private static volatile String pairHost;
    private static volatile int pairPort = -1;

    private PowerHelper() {}

    static String status() {
        return status;
    }

    static boolean ready() {
        Socket s = sock;
        return s != null && s.isConnected() && !s.isClosed() && out != null;
    }

    static boolean paired(Context c) {
        return Prefs.sp(c).getBoolean("adbPaired", false);
    }

    private static void setStatus(String s) {
        status = s;
        android.util.Log.i("FlexDuo", "helper: " + s);
    }

    // ------------------------------------------------------------ pairing

    /** Listen for the "Pair device with pairing code" dialog and offer a notification to type the code. */
    static void startPairing(Context c) {
        final Context app = c.getApplicationContext();
        stopPairDiscovery();
        pairPort = -1;
        pairMdns = new AdbMdns(app, AdbMdns.SERVICE_TYPE_TLS_PAIRING, (host, port) -> {
            if (host != null && port > 0) {
                pairHost = host.getHostAddress();
                pairPort = port;
                MAIN.post(() -> notifyPair(app, "Pairing dialog found. Pull down this notification and enter the 6-digit code."));
            }
        });
        pairMdns.start();
        setStatus("Waiting for the pairing dialog");
        notifyPair(app, "In Wireless debugging, tap \"Pair device with pairing code\", then enter the code here.");
    }

    private static void stopPairDiscovery() {
        if (pairMdns != null) {
            try {
                pairMdns.stop();
            } catch (Exception ignored) {
            }
            pairMdns = null;
        }
    }

    /** Called with what the user typed in the notification: the code, or "port code". */
    static void pair(Context c, String typed) {
        final Context app = c.getApplicationContext();
        String t = typed == null ? "" : typed.trim();
        String[] parts = t.split("[\\s:]+");
        String code = parts[parts.length - 1];
        int port = pairPort;
        if (parts.length >= 2) {
            try {
                port = Integer.parseInt(parts[parts.length - 2]);
            } catch (NumberFormatException ignored) {
            }
        }
        final int fport = port;
        final String host = pairHost != null ? pairHost : "127.0.0.1";
        if (fport <= 0) {
            notifyPair(app, "Couldn't find the pairing dialog. Keep it open, or type the port and code, e.g. 37123 123456.");
            return;
        }
        notifyPair(app, "Pairing...");
        SETUP.execute(() -> {
            try {
                AdbManager.get(app).pair(host, fport, code);
                Prefs.putBool(app, "adbPaired", true);
                log(app, "Helper: paired");
                stopPairDiscovery();
                setStatus("Paired. Starting the helper...");
                MAIN.post(() -> notifyPair(app, "Paired. Starting the helper..."));
                String r = startBlocking(app);
                MAIN.post(() -> notifyPair(app, r));
            } catch (Throwable e) {
                setStatus("Pairing failed: " + e);
                log(app, "Helper: pairing failed: " + e);
                MAIN.post(() -> notifyPair(app, "Pairing failed (" + e.getMessage() + "). Open the dialog again and retry."));
            }
        });
    }

    private static void notifyPair(Context c, String text) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Power helper setup", NotificationManager.IMPORTANCE_HIGH));
        Intent i = new Intent(c, PairReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        RemoteInput ri = new RemoteInput.Builder(REPLY_KEY).setLabel("Pairing code").build();
        Notification.Action act = new Notification.Action.Builder(
                Icon.createWithResource(c, R.drawable.ic_keyboard), "Enter code", pi).addRemoteInput(ri).build();
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_fold)
                .setContentTitle("FlexDuo power helper")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .addAction(act)
                .setOnlyAlertOnce(true)
                .build();
        try {
            nm.notify(NOTIF_ID, n);
        } catch (SecurityException ignored) {
        }
    }

    static void clearNotification(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIF_ID);
    }

    // ------------------------------------------------------------ starting

    /** Connect to the helper if it's running, otherwise start it through wireless debugging. */
    static void start(Context c, Done done) {
        final Context app = c.getApplicationContext();
        if (busy) return;
        SETUP.execute(() -> {
            String r = startBlocking(app);
            if (done != null) MAIN.post(() -> done.on(r));
        });
    }

    private static final String LOG = "/data/local/tmp/flexduo_helper.log";

    private static String startBlocking(Context app) {
        busy = true;
        try {
            if (linkUp(app)) return setAndGet(app, "Running");
            if (!paired(app)) return setAndGet(app, "Not paired yet: tap Pair first");
            boolean turnedOn = false;
            if (canWriteSecure(app) && Settings.Global.getInt(app.getContentResolver(), "adb_wifi_enabled", 0) == 0) {
                // We were granted this the first time; switch Wireless debugging on just for the start.
                Settings.Global.putInt(app.getContentResolver(), "adb_wifi_enabled", 1);
                turnedOn = true;
                log(app, "Helper: switched Wireless debugging on");
                Thread.sleep(2500);
            }
            setStatus("Connecting to wireless debugging...");
            AdbManager m = AdbManager.get(app);
            if (!m.isConnected()) {
                try {
                    if (!m.connectTls(app, 12000)) {
                        return setAndGet(app, "Couldn't connect: is Wireless debugging on, with Wi-Fi?");
                    }
                } catch (io.github.muntashirakon.adb.AdbPairingRequiredException e) {
                    Prefs.putBool(app, "adbPaired", false);
                    return setAndGet(app, "Wireless debugging wants pairing again: tap Pair");
                }
            }
            log(app, "Helper: connected to wireless debugging");
            int port = 20000 + new SecureRandom().nextInt(30000);
            String token = randomToken();
            Prefs.putInt(app, "helperPort", port);
            Prefs.putStr(app, "helperToken", token);
            String apk = app.getApplicationInfo().sourceDir;
            String run = "app_process /system/bin --nice-name=flexduo_helper com.gerf.flexduo.Helper " + port + " " + token;
            String cmd = "export CLASSPATH='" + apk + "'; echo \"start $(date)\" > " + LOG + "; "
                    + "(setsid nohup " + run + " || nohup " + run + ") </dev/null >>" + LOG + " 2>&1 &";
            String o1 = shell(m, cmd, 4000);
            if (!o1.trim().isEmpty()) log(app, "Helper start said: " + clip(o1));
            if (!canWriteSecure(app)) {
                shell(m, "pm grant " + app.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS", 4000);
            }
            for (int i = 0; i < 24 && !linkUp(app); i++) Thread.sleep(250);
            if (!ready()) {
                // Find out why: the helper's own output and whether it is running at all.
                String why = shell(m, "cat " + LOG + "; echo ---; ps -A | grep flexduo", 4000);
                if (turnedOn) Settings.Global.putInt(app.getContentResolver(), "adb_wifi_enabled", 0);
                return setAndGet(app, "Helper didn't start: " + clip(why));
            }
            if (turnedOn) Settings.Global.putInt(app.getContentResolver(), "adb_wifi_enabled", 0);
            MAIN.post(() -> clearNotification(app));
            return setAndGet(app, "Running");
        } catch (Throwable e) {
            return setAndGet(app, "Couldn't start: " + e);
        } finally {
            busy = false;
        }
    }

    private static String setAndGet(Context app, String s) {
        setStatus(s);
        log(app, "Helper: " + s);
        return s;
    }

    private static String clip(String s) {
        String t = s.replace('\n', ' ').replaceAll("\\s+", " ").trim();
        return t.length() > 420 ? t.substring(t.length() - 420) : t;
    }

    /** Same event log as the service, so Copy status shows each setup step. */
    static void log(Context app, String s) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date()) + "  " + s;
        String old = Prefs.str(app, "diagLog");
        StringBuilder sb = new StringBuilder(line);
        if (!old.isEmpty()) {
            String[] lines = old.split("\n");
            for (int i = 0; i < Math.min(lines.length, 9); i++) sb.append('\n').append(lines[i]);
        }
        Prefs.putStr(app, "diagLog", sb.toString());
        Prefs.putStr(app, "diag", line);
    }

    private static boolean canWriteSecure(Context c) {
        return c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    private static String randomToken() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x));
        return sb.toString();
    }

    /** Run one command through the ADB shell; returns what it printed (waits up to waitMs). */
    private static String shell(AdbManager m, String cmd, long waitMs) throws Exception {
        AdbStream st = m.openStream("shell:" + cmd);
        InputStream is = st.openInputStream();
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        long until = System.currentTimeMillis() + waitMs;
        try {
            while (System.currentTimeMillis() < until) {
                if (is.available() > 0) {
                    int n = is.read(buf);
                    if (n < 0) break;
                    bo.write(buf, 0, n);
                } else if (st.isClosed()) {
                    break;
                } else {
                    Thread.sleep(50);
                }
            }
        } catch (Exception ignored) {
        } finally {
            try {
                st.close();
            } catch (Exception ignored) {
            }
        }
        return bo.toString("UTF-8");
    }

    /** Open (or check) the socket to a running helper. */
    private static synchronized boolean linkUp(Context app) {
        if (ready()) {
            try {
                out.writeByte('P');
                out.flush();
                if (in.readByte() == 'P') return true;
            } catch (Exception e) {
                dropLink();
            }
        }
        int port = Prefs.sp(app).getInt("helperPort", 0);
        String token = Prefs.str(app, "helperToken");
        if (port <= 0 || token.isEmpty()) return false;
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress("127.0.0.1", port), 800);
            s.setTcpNoDelay(true);
            s.setSoTimeout(4000);
            DataOutputStream o = new DataOutputStream(s.getOutputStream());
            DataInputStream i = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            o.writeUTF(token);
            o.flush();
            String hello = i.readUTF();
            if (!hello.startsWith("ok")) {
                s.close();
                return false;
            }
            if (!hello.contains("v=" + Helper.VERSION + " ")) {
                // An older helper from a previous FlexDuo version: stop it so the new one can start.
                try {
                    o.writeByte('Q');
                    o.flush();
                } catch (Exception ignored) {
                }
                s.close();
                log(app, "Helper: replacing an older helper (" + hello + ")");
                return false;
            }
            sock = s;
            out = o;
            in = i;
            setStatus("Running (" + hello.substring(3) + ")");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void dropLink() {
        try {
            if (sock != null) sock.close();
        } catch (Exception ignored) {
        }
        sock = null;
        out = null;
        in = null;
    }

    static void stop(Context c) {
        LINK.execute(() -> {
            try {
                if (ready()) {
                    out.writeByte('Q');
                    out.flush();
                }
            } catch (Exception ignored) {
            }
            dropLink();
            setStatus("Stopped");
        });
    }

    // ------------------------------------------------------------ commands

    /** Mouse-wheel scroll at (x, y), sent as you move: live two-finger scrolling. */
    static void scroll(float x, float y, float h, float v) {
        if (!ready()) return;
        LINK.execute(() -> {
            try {
                synchronized (PowerHelper.class) {
                    DataOutputStream o = out;
                    if (o == null) return;
                    o.writeByte('S');
                    o.writeFloat(x);
                    o.writeFloat(y);
                    o.writeFloat(h);
                    o.writeFloat(v);
                    o.flush();
                }
            } catch (Exception e) {
                dropLink();
            }
        });
    }

    /** Put the app's window into a mode (1 full screen, 5 pop-up) with optional bounds, using way 0, 1 or 2. */
    static void moveTask(String pkg, int mode, int method, Rect bounds, Done done) {
        LINK.execute(() -> {
            String r;
            try {
                if (!ready()) throw new IllegalStateException("helper not running");
                synchronized (PowerHelper.class) {
                    out.writeByte('X');
                    out.writeUTF(pkg);
                    out.writeInt(mode);
                    out.writeInt(method);
                    out.writeInt(bounds == null ? 0 : bounds.left);
                    out.writeInt(bounds == null ? 0 : bounds.top);
                    out.writeInt(bounds == null ? 0 : bounds.right);
                    out.writeInt(bounds == null ? 0 : bounds.bottom);
                    out.flush();
                    r = in.readUTF();
                }
            } catch (Exception e) {
                dropLink();
                r = "helper error: " + e.getMessage();
            }
            final String fr = r;
            if (done != null) MAIN.post(() -> done.on(fr));
        });
    }

    /** Resize the app's pop-up window in place. */
    static void resizeTask(String pkg, Rect bounds, Done done) {
        LINK.execute(() -> {
            String r;
            try {
                if (!ready()) throw new IllegalStateException("helper not running");
                synchronized (PowerHelper.class) {
                    out.writeByte('Z');
                    out.writeUTF(pkg);
                    out.writeInt(bounds.left);
                    out.writeInt(bounds.top);
                    out.writeInt(bounds.right);
                    out.writeInt(bounds.bottom);
                    out.flush();
                    r = in.readUTF();
                }
            } catch (Exception e) {
                dropLink();
                r = "helper error: " + e.getMessage();
            }
            final String fr = r;
            if (done != null) MAIN.post(() -> done.on(fr));
        });
    }

    /** Back to full screen from a pop-up, leaving no half-height size behind. */
    static void restoreTask(String pkg, Rect full, Done done) {
        LINK.execute(() -> {
            String r;
            try {
                if (!ready()) throw new IllegalStateException("helper not running");
                synchronized (PowerHelper.class) {
                    out.writeByte('R');
                    out.writeUTF(pkg);
                    out.writeInt(full.left);
                    out.writeInt(full.top);
                    out.writeInt(full.right);
                    out.writeInt(full.bottom);
                    out.flush();
                    r = in.readUTF();
                }
            } catch (Exception e) {
                dropLink();
                r = "helper error: " + e.getMessage();
            }
            final String fr = r;
            if (done != null) MAIN.post(() -> done.on(fr));
        });
    }

    /** Reconnect quietly (e.g. after FlexDuo restarts); start it again if allowed to. */
    static void wake(Context c) {
        final Context app = c.getApplicationContext();
        SETUP.execute(() -> {
            if (linkUp(app)) return;
            if (Prefs.sp(app).getBoolean("helperAuto", true) && paired(app) && canWriteSecure(app)) startBlocking(app);
        });
    }
}
