package com.gerf.flexduo;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

/**
 * Works out how the phone is posed from the hinge angle sensor plus gravity.
 *
 * Seated (laptop) = half open AND the hinge lying level. The hinge axis is shared by both
 * halves, so the share of gravity along it tells "hinge level" (laptop) from "hinge upright"
 * (book) whichever half holds the accelerometer.
 */
final class Posture implements SensorEventListener {
    static final int UNKNOWN = -1, CLOSED = 0, PARTIAL = 1, SEATED = 2, BOOK = 3, FLAT = 4;

    interface Listener {
        void onPostureData(Posture p);
    }

    private final Context ctx;
    private final SensorManager sm;
    private final Sensor hinge;
    private final Sensor grav;
    private final boolean gravIsAccel;
    private final Listener listener;
    private boolean running, gravOn;

    float angle = -1f;
    final float[] g = new float[3];
    boolean hasG;

    Posture(Context c, Listener l) {
        ctx = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        listener = l;
        sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        hinge = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE);
        Sensor gr = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
        gravIsAccel = gr == null;
        grav = gr != null ? gr : (sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER));
    }

    boolean hasHinge() {
        return hinge != null;
    }

    void start() {
        if (running || sm == null) return;
        running = true;
        if (hinge != null) sm.registerListener(this, hinge, SensorManager.SENSOR_DELAY_NORMAL);
    }

    void stop() {
        if (sm != null) sm.unregisterListener(this);
        running = false;
        gravOn = false;
        hasG = false;
    }

    /** Gravity is only needed while the phone is part-open, so it's off the rest of the time. */
    private void setGrav(boolean on) {
        if (grav == null || on == gravOn) return;
        gravOn = on;
        if (on) {
            sm.registerListener(this, grav, SensorManager.SENSOR_DELAY_NORMAL);
        } else {
            sm.unregisterListener(this, grav);
            hasG = false;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_HINGE_ANGLE) {
            angle = e.values[0];
            setGrav(angle > 15f && angle < 172f);
        } else {
            if (gravIsAccel && hasG) {
                for (int i = 0; i < 3; i++) g[i] = g[i] * 0.8f + e.values[i] * 0.2f;
            } else {
                g[0] = e.values[0];
                g[1] = e.values[1];
                g[2] = e.values[2];
            }
            hasG = true;
        }
        if (listener != null) listener.onPostureData(this);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    /** 0 = hinge level (laptop pose), 1 = hinge pointing straight up (book pose). */
    float hingeTilt() {
        if (!hasG) return 0f;
        float mag = (float) Math.sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]);
        if (mag < 1f) return 0f;
        float along = Prefs.hingeAxis(ctx) == 0 ? g[0] : g[1];
        return Math.abs(along) / mag;
    }

    int classify(boolean wasSeated) {
        if (angle < 0) return UNKNOWN;
        int min = Prefs.minAngle(ctx), max = Prefs.maxAngle(ctx);
        int slack = wasSeated ? 8 : 0;
        if (angle < 25f) return CLOSED;
        if (angle >= min - slack && angle <= max + slack) {
            if (!Prefs.requireLaptop(ctx)) return SEATED;
            if (!hasG) return PARTIAL; // wait for gravity before deciding laptop vs book
            float limit = wasSeated ? 0.6f : 0.45f;
            return hingeTilt() <= limit ? SEATED : BOOK;
        }
        if (angle > max) return FLAT;
        return PARTIAL;
    }

    static String name(int p) {
        switch (p) {
            case CLOSED: return "Closed";
            case PARTIAL: return "Part open";
            case SEATED: return "Seated (laptop)";
            case BOOK: return "Book";
            case FLAT: return "Open flat";
            default: return "Unknown";
        }
    }
}
