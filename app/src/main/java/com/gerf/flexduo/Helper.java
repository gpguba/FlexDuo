package com.gerf.flexduo;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;

/**
 * The power helper. FlexDuo starts this through its own wireless-debugging connection with
 * {@code app_process}, so it runs with the same rights as a PC's {@code adb shell}. It listens on
 * 127.0.0.1 and only obeys a client that sends the random token FlexDuo started it with.
 *
 * Commands (DataInput, one byte each):
 *   'P' ping            -> 'P'
 *   'S' x y h v         scroll like a mouse wheel at (x, y), no reply
 *   'W' pkg mode l t r b   move the app's task to windowing mode (1 full screen, 5 pop-up) with bounds
 *   'C' command         run a shell command -> output
 *   'Q'                 quit
 *
 * Runs outside the app (no Context), so it only uses framework classes.
 */
public final class Helper {
    private static Object inputManager;
    private static Method injectMethod;

    public static void main(String[] args) {
        if (args.length < 2) return;
        int port = Integer.parseInt(args[0]);
        String token = args[1];
        ServerSocket server;
        try {
            server = new ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"));
        } catch (Exception e) {
            System.exit(1);
            return;
        }
        try {
            setUpInput();
        } catch (Throwable t) {
            System.err.println("FlexDuo helper: no input injection: " + t);
        }
        while (true) {
            try {
                final Socket s = server.accept();
                new Thread(() -> serve(s, token), "flexduo-client").start();
            } catch (Exception e) {
                SystemClock.sleep(200);
            }
        }
    }

    private static void serve(Socket s, String token) {
        try {
            s.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            if (!token.equals(in.readUTF())) {
                s.close();
                return;
            }
            out.writeUTF("ok uid=" + android.os.Process.myUid() + " input=" + (injectMethod != null));
            out.flush();
            while (true) {
                int op = in.readByte();
                switch (op) {
                    case 'P':
                        out.writeByte('P');
                        out.flush();
                        break;
                    case 'S': {
                        float x = in.readFloat(), y = in.readFloat(), h = in.readFloat(), v = in.readFloat();
                        scroll(x, y, h, v);
                        break;
                    }
                    case 'W': {
                        String pkg = in.readUTF();
                        int mode = in.readInt();
                        int l = in.readInt(), t = in.readInt(), r = in.readInt(), b = in.readInt();
                        Rect bounds = r > l && b > t ? new Rect(l, t, r, b) : null;
                        out.writeUTF(moveTask(pkg, mode, bounds));
                        out.flush();
                        break;
                    }
                    case 'C':
                        out.writeUTF(run(in.readUTF()));
                        out.flush();
                        break;
                    case 'Q':
                        System.exit(0);
                        return;
                    default:
                        s.close();
                        return;
                }
            }
        } catch (Exception e) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------ input

    private static void setUpInput() throws Exception {
        try {
            Class<?> g = Class.forName("android.hardware.input.InputManagerGlobal");
            inputManager = g.getMethod("getInstance").invoke(null);
            injectMethod = g.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (Throwable t) {
            Class<?> c = Class.forName("android.hardware.input.InputManager");
            inputManager = c.getMethod("getInstance").invoke(null);
            injectMethod = c.getMethod("injectInputEvent", InputEvent.class, int.class);
        }
    }

    /** A mouse-wheel event at (x, y): apps scroll by it straight away, with no touch involved. */
    private static void scroll(float x, float y, float h, float v) {
        if (injectMethod == null) return;
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] props = {new MotionEvent.PointerProperties()};
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords()};
        coords[0].x = x;
        coords[0].y = y;
        coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, h);
        coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, v);
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, props, coords, 0, 0, 1f, 1f,
                0, 0, InputDevice.SOURCE_MOUSE, 0);
        try {
            injectMethod.invoke(inputManager, e, 0);
        } catch (Throwable ignored) {
        }
        e.recycle();
    }

    // ------------------------------------------------------------ windows

    /** Same call the launcher makes for "Open in pop-up view": relaunch the task with a mode and bounds. */
    private static String moveTask(String pkg, int mode, Rect bounds) {
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            int taskId = findTask(atm, pkg);
            if (taskId < 0) return "no running task for " + pkg;
            ActivityOptions o = ActivityOptions.makeBasic();
            ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, mode);
            if (bounds != null) o.setLaunchBounds(bounds);
            Method start = atm.getClass().getMethod("startActivityFromRecents", int.class, Bundle.class);
            Object res = start.invoke(atm, taskId, o.toBundle());
            return "task " + taskId + " mode " + mode + " result " + res;
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "move failed: " + c;
        }
    }

    private static int findTask(Object atm, String pkg) throws Exception {
        for (Method m : atm.getClass().getMethods()) {
            if (!m.getName().equals("getTasks")) continue;
            Class<?>[] p = m.getParameterTypes();
            Object[] a = new Object[p.length];
            boolean firstInt = true;
            for (int i = 0; i < p.length; i++) {
                if (p[i] == int.class) {
                    a[i] = firstInt ? 30 : -1; // max tasks, then "any display"
                    firstInt = false;
                } else if (p[i] == boolean.class) {
                    a[i] = false;
                } else {
                    a[i] = null;
                }
            }
            Object list = m.invoke(atm, a);
            if (!(list instanceof List)) continue;
            for (Object ti : (List<?>) list) {
                int id = ti.getClass().getField("taskId").getInt(ti);
                ComponentName base = (ComponentName) ti.getClass().getField("baseActivity").get(ti);
                ComponentName top = (ComponentName) ti.getClass().getField("topActivity").get(ti);
                if ((base != null && pkg.equals(base.getPackageName())) || (top != null && pkg.equals(top.getPackageName()))) {
                    return id;
                }
            }
            return -1;
        }
        return -1;
    }

    // ------------------------------------------------------------ shell

    private static String run(String cmd) {
        try {
            Process p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            InputStream is = p.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0 && bo.size() < 16000) bo.write(buf, 0, n);
            p.waitFor();
            return bo.toString("UTF-8");
        } catch (Exception e) {
            return "error: " + e;
        }
    }
}
