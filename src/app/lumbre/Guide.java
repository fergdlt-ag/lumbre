package app.lumbre;

import android.content.Context;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.view.Surface;

/** Where we are and which way the phone points, only while the open map is on the screen. Nothing of this is sent or kept. */
final class Guide implements SensorEventListener, LocationListener {
    private final Context c;
    private final Runnable moved;
    private float north; // what a compass is wrong by, here
    private boolean on;
    int[] here;                 // null until the satellites say so
    float look = Float.NaN;     // degrees from the north, or not known

    Guide(Context c, Runnable moved) {
        this.c = c;
        this.moved = moved;
    }

    void start() {
        if (on) return;
        on = true;
        SensorManager s = c.getSystemService(SensorManager.class);
        Sensor turn = s.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (turn != null) s.registerListener(this, turn, SensorManager.SENSOR_DELAY_UI);
        LocationManager lm = c.getSystemService(LocationManager.class);
        try {
            Location last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last != null && android.os.SystemClock.elapsedRealtimeNanos() - last.getElapsedRealtimeNanos() < 10 * 60_000_000_000L) onLocationChanged(last);
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 0, this, Looper.getMainLooper());
        } catch (RuntimeException e) {
            android.util.Log.w("lumbre", "guide", e); // not allowed any more, or no satellites in this device
        }
    }

    void stop() {
        if (!on) return;
        on = false;
        c.getSystemService(SensorManager.class).unregisterListener(this);
        c.getSystemService(LocationManager.class).removeUpdates(this);
    }

    @Override
    public void onLocationChanged(Location l) {
        if (l.hasAccuracy() && l.getAccuracy() > 200) return;
        here = new int[]{(int) Math.round(l.getLatitude() * 1e6), (int) Math.round(l.getLongitude() * 1e6)};
        north = new GeomagneticField((float) l.getLatitude(), (float) l.getLongitude(), (float) l.getAltitude(), System.currentTimeMillis()).getDeclination();
        moved.run();
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        float[] m = new float[9], r = new float[9], turn = new float[3];
        SensorManager.getRotationMatrixFromVector(m, e.values);
        @SuppressWarnings("deprecation") int screen = c.getSystemService(android.view.WindowManager.class).getDefaultDisplay().getRotation();
        boolean up = Math.abs(m[7]) > .7f && screen == Surface.ROTATION_0; // held like a window, and not like a plate
        int x = up ? SensorManager.AXIS_X : screen == Surface.ROTATION_90 ? SensorManager.AXIS_Y : screen == Surface.ROTATION_180 ? SensorManager.AXIS_MINUS_X
                : screen == Surface.ROTATION_270 ? SensorManager.AXIS_MINUS_Y : SensorManager.AXIS_X;
        int y = up ? SensorManager.AXIS_Z : screen == Surface.ROTATION_90 ? SensorManager.AXIS_MINUS_X : screen == Surface.ROTATION_180 ? SensorManager.AXIS_MINUS_Y
                : screen == Surface.ROTATION_270 ? SensorManager.AXIS_X : SensorManager.AXIS_Y;
        if (!SensorManager.remapCoordinateSystem(m, x, y, r)) return;
        float now = (float) ((Math.toDegrees(SensorManager.getOrientation(r, turn)[0]) + north + 720) % 360);
        if (Float.isNaN(look)) look = now;
        else {
            float by = (now - look + 540) % 360 - 180;
            if (Math.abs(by) < 2) return; // a hand is never still
            look = (look + by * .3f + 360) % 360;
        }
        moved.run();
    }

    @Override
    public void onAccuracyChanged(Sensor s, int how) { }

    @Override
    public void onProviderEnabled(String p) { }

    @Override
    public void onProviderDisabled(String p) { }

    @Override
    @SuppressWarnings("deprecation")
    public void onStatusChanged(String p, int s, Bundle b) { }
}
