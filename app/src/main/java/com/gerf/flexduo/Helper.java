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
 *   'X' pkg mode method l t r b   the same, choosing one of three ways (see moveTask)
 *   'R' pkg l t r b     back to full screen (bounds = the whole screen) -> what it did
 *   'Z' pkg l t r b     resize the app's pop-up -> what it did
 *   'C' command         run a shell command -> output
 *   'Q'                 quit
 *
 * Runs outside the app (no Context), so it only uses framework classes.
 */
public final class Helper {
    /** Bumped when the protocol changes, so FlexDuo replaces an older helper that's still running. */
    static final int VERSION = 4;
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
            out.writeUTF("ok v=" + VERSION + " uid=" + android.os.Process.myUid() + " input=" + (injectMethod != null));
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
                        out.writeUTF(moveTask(pkg, mode, 0, bounds));
                        out.flush();
                        break;
                    }
                    case 'X': {
                        String pkg = in.readUTF();
                        int mode = in.readInt();
                        int method = in.readInt();
                        int l = in.readInt(), t = in.readInt(), r = in.readInt(), b = in.readInt();
                        Rect bounds = r > l && b > t ? new Rect(l, t, r, b) : null;
                        out.writeUTF(moveTask(pkg, mode, method, bounds));
                        out.flush();
                        break;
                    }
                    case 'R': {
                        String pkg = in.readUTF();
                        int l = in.readInt(), t = in.readInt(), r = in.readInt(), b = in.readInt();
                        out.writeUTF(restoreTask(pkg, new Rect(l, t, r, b)));
                        out.flush();
                        break;
                    }
                    case 'Z': {
                        String pkg = in.readUTF();
                        int l = in.readInt(), t = in.readInt(), r = in.readInt(), b = in.readInt();
                        out.writeUTF(resizeOnly(pkg, new Rect(l, t, r, b)));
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

    /**
     * Put the app's task into a windowing mode (1 full screen, 5 pop-up) with bounds, one of three ways:
     * 0 = relaunch from recents with options (what the launcher's "Open in pop-up view" does),
     * 1 = setTaskWindowingMode + resizeTask, 2 = the am shell commands.
     */
    private static String moveTask(String pkg, int mode, int method, Rect bounds) {
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            ComponentName[] comp = new ComponentName[1];
            int taskId = findTask(atm, pkg, comp);
            if (taskId < 0) return "no running task for " + pkg;
            switch (method) {
                case 0: {
                    ActivityOptions o = ActivityOptions.makeBasic();
                    ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, mode);
                    if (bounds != null) o.setLaunchBounds(bounds);
                    Method start = atm.getClass().getMethod("startActivityFromRecents", int.class, Bundle.class);
                    Object res = start.invoke(atm, taskId, o.toBundle());
                    return "recents: task " + taskId + " result " + res;
                }
                case 1: {
                    StringBuilder r = new StringBuilder("task " + taskId + ": ");
                    Method swm = findMethod(atm, "setTaskWindowingMode", 3);
                    if (swm != null) {
                        swm.invoke(atm, taskId, mode, true);
                        r.append("setTaskWindowingMode ok; ");
                    } else {
                        r.append("no setTaskWindowingMode; ");
                    }
                    if (bounds != null) {
                        Method rt = findMethod(atm, "resizeTask", 3);
                        if (rt != null) r.append("resizeTask ").append(rt.invoke(atm, taskId, bounds, 0));
                        else r.append("no resizeTask");
                    }
                    return r.toString();
                }
                default: {
                    String a = comp[0] == null ? "no component"
                            : run("am start --windowingMode " + mode + " -n " + comp[0].flattenToShortString());
                    String b = bounds == null ? "" : run("am task resize " + taskId + " " + bounds.left + " " + bounds.top
                            + " " + bounds.right + " " + bounds.bottom);
                    return "am: " + a.trim() + " | " + b.trim();
                }
            }
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "method " + method + " failed: " + c;
        }
    }

    /**
     * Back to full screen, making sure no half-height size is left behind: stretch the pop-up to the
     * whole screen first, then switch the task to full-screen mode every way we know.
     */
    private static String restoreTask(String pkg, Rect full) {
        StringBuilder r = new StringBuilder();
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            ComponentName[] comp = new ComponentName[1];
            int taskId = findTask(atm, pkg, comp);
            if (taskId < 0) return "no running task for " + pkg;
            r.append("task ").append(taskId).append(": ");
            Method rt = findMethod(atm, "resizeTask", 3);
            if (rt != null) {
                try {
                    r.append("resize ").append(rt.invoke(atm, taskId, full, 0)).append("; ");
                } catch (Throwable t) {
                    r.append("resize failed; ");
                }
            }
            try {
                ActivityOptions o = ActivityOptions.makeBasic();
                ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, 1);
                Method start = atm.getClass().getMethod("startActivityFromRecents", int.class, Bundle.class);
                r.append("recents ").append(start.invoke(atm, taskId, o.toBundle())).append("; ");
            } catch (Throwable t) {
                r.append("recents failed; ");
            }
            Method swm = findMethod(atm, "setTaskWindowingMode", 3);
            if (swm != null) {
                try {
                    swm.invoke(atm, taskId, 1, true);
                    r.append("setMode ok");
                } catch (Throwable t) {
                    r.append("setMode failed");
                }
            }
        } catch (Throwable t) {
            r.append("failed: ").append(t.getCause() != null ? t.getCause() : t);
        }
        return r.toString();
    }

    /** Resize a pop-up in place (resizeTask), falling back to relaunching it with the new bounds. */
    private static String resizeOnly(String pkg, Rect bounds) {
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            ComponentName[] comp = new ComponentName[1];
            int taskId = findTask(atm, pkg, comp);
            if (taskId < 0) return "no running task for " + pkg;
            Method rt = findMethod(atm, "resizeTask", 3);
            if (rt != null) {
                try {
                    Object ok = rt.invoke(atm, taskId, bounds, 0);
                    if (Boolean.TRUE.equals(ok)) return "resizeTask ok";
                } catch (Throwable ignored) {
                }
            }
            ActivityOptions o = ActivityOptions.makeBasic();
            ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, 5);
            o.setLaunchBounds(bounds);
            Method start = atm.getClass().getMethod("startActivityFromRecents", int.class, Bundle.class);
            return "relaunched " + start.invoke(atm, taskId, o.toBundle());
        } catch (Throwable t) {
            return "resize failed: " + (t.getCause() != null ? t.getCause() : t);
        }
    }

    private static Method findMethod(Object o, String name, int params) {
        for (Method m : o.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == params) return m;
        }
        return null;
    }

    private static int findTask(Object atm, String pkg, ComponentName[] compOut) throws Exception {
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
                    compOut[0] = base != null && pkg.equals(base.getPackageName()) ? base : top;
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
