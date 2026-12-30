package app.lumbre

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where we are and which way the phone points, only while the open map is on the screen. Nothing of this is sent or kept. */
class Guide(private val c: Context, private val moved: Runnable) : SensorEventListener, LocationListener {
    private var north = 0f // what a compass is wrong by, here
    private var on = false
    @JvmField var here: IntArray? = null // null until the satellites say so
    @JvmField var look = Float.NaN       // degrees from the north, or not known

    fun start() {
        if (on) return
        on = true
        val s = c.getSystemService(SensorManager::class.java)
        s.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { s.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        val lm = c.getSystemService(LocationManager::class.java)
        try {
            val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (last != null && SystemClock.elapsedRealtimeNanos() - last.elapsedRealtimeNanos < 10 * 60_000_000_000L) onLocationChanged(last)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 0f, this, Looper.getMainLooper())
        } catch (e: RuntimeException) {
            Log.w("lumbre", "guide", e) // not allowed any more, or no satellites in this device
        }
    }

    fun stop() {
        if (!on) return
        on = false
        c.getSystemService(SensorManager::class.java).unregisterListener(this)
        c.getSystemService(LocationManager::class.java).removeUpdates(this)
    }

    override fun onLocationChanged(l: Location) {
        if (l.hasAccuracy() && l.accuracy > 200) return
        here = intArrayOf((l.latitude * 1e6).roundToInt(), (l.longitude * 1e6).roundToInt())
        north = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis()).declination
        moved.run()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val m = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(m, e.values)
        @Suppress("DEPRECATION") val screen = c.getSystemService(WindowManager::class.java).defaultDisplay.rotation
        val up = abs(m[7]) > .7f && screen == Surface.ROTATION_0 // held like a window, and not like a plate
        val x = when {
            up -> SensorManager.AXIS_X
            screen == Surface.ROTATION_90 -> SensorManager.AXIS_Y
            screen == Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X
            screen == Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y
            else -> SensorManager.AXIS_X
        }
        val y = when {
            up -> SensorManager.AXIS_Z
            screen == Surface.ROTATION_90 -> SensorManager.AXIS_MINUS_X
            screen == Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_Y
            screen == Surface.ROTATION_270 -> SensorManager.AXIS_X
            else -> SensorManager.AXIS_Y
        }
        val r = FloatArray(9)
        if (!SensorManager.remapCoordinateSystem(m, x, y, r)) return
        val now = ((Math.toDegrees(SensorManager.getOrientation(r, FloatArray(3))[0].toDouble()) + north + 720) % 360).toFloat()
        if (look.isNaN()) look = now
        else {
            val by = (now - look + 540) % 360 - 180
            if (abs(by) < 2) return // a hand is never still
            look = (look + by * .3f + 360) % 360
        }
        moved.run()
    }

    override fun onAccuracyChanged(s: Sensor?, how: Int) {}

    override fun onProviderEnabled(p: String) {}

    override fun onProviderDisabled(p: String) {}

    @Deprecated("Android up to 9 still calls it")
    override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {
    }
}
