package app.lumbre

import android.Manifest
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Where this phone is, asked once and only while somebody looks at a map of ours. An outing is followed by the radio. */
class Locator(private val a: MainActivity) {
    private var fixing: LocationListener? = null
    private val timer = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        stop()
        a.toast(R.string.search_move)
    }

    private fun satellites() = a.getSystemService(LocationManager::class.java)

    /** Has the person switched the satellites on? */
    fun on() = satellites().isProviderEnabled(LocationManager.GPS_PROVIDER)

    /** One fix, only on request, and only while this map is visible. */
    fun fix(center: (IntArray) -> Unit) {
        stop()
        if (!a.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            a.ask(Allow.NEAR, R.string.search_why, Manifest.permission.ACCESS_COARSE_LOCATION)
            return
        }
        val last = near()
        if (last != null) {
            center(last)
            return
        }
        val lm = satellites()
        val ear = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                if (this !== fixing) return
                stop()
                center(at(l))
            }

            override fun onProviderDisabled(provider: String) {}

            override fun onProviderEnabled(provider: String) {}

            @Deprecated("Older phones still call it, and without it they stop")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }
        }
        fixing = ear
        var started = false
        for (provider in lm.getProviders(true)) {
            if (provider == LocationManager.PASSIVE_PROVIDER) continue
            try {
                lm.requestLocationUpdates(provider, 0L, 0f, ear)
                started = true
            } catch (e: SecurityException) { // then another one
            } catch (e: IllegalArgumentException) {
            }
        }
        if (started) {
            timer.postDelayed(timeout, 15000)
            a.toast(R.string.search_wait)
        } else timeout.run()
    }

    fun stop() {
        timer.removeCallbacks(timeout)
        fixing?.let { satellites().removeUpdates(it) }
        fixing = null
    }

    /** Where a phone last knew that it was, without asking the satellites. */
    fun near(): IntArray? {
        val lm = satellites()
        var best: Location? = null
        val ways = try {
            lm.getProviders(true)
        } catch (e: SecurityException) {
            return null
        }
        for (way in ways) {
            val l: Location = try {
                lm.getLastKnownLocation(way)
            } catch (e: SecurityException) {
                null
            } ?: continue
            if (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos < 600_000_000_000L && l.elapsedRealtimeNanos > (best?.elapsedRealtimeNanos ?: Long.MIN_VALUE)) best = l
        }
        return best?.let { at(it) }
    }

    private fun at(l: Location) = intArrayOf(Spot.millionths(l.latitude), Spot.millionths(l.longitude))
}
