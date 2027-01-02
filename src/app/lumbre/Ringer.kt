package app.lumbre

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

/**
 * Rings as the telephone does: with its melody, its volume and its way of trembling, and not if it is silent. We do it ourselves,
 * because a notification with a sound of its own was not heard: nothing came out of the emulated Android 16, and somebody said the same of a real phone.
 */
class Ringer(private val c: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val use = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val wake = c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumbre:ring").also { it.setReferenceCounted(false) }
    private val vibrator = c.getSystemService(Vibrator::class.java)
    private var melody: Ringtone? = null
    private val again = object : Runnable { // Android 8 knows nothing of repeating
        override fun run() {
            melody?.let { if (!it.isPlaying) it.play() }
            main.postDelayed(this, 1000)
        }
    }

    private val enough = Runnable { stop() }

    /** From the main thread, like "stop". After the longest that a call can ring it stops by itself, whatever else has got stuck. */
    fun start(most: Long = Calls.RING + 5000) {
        stop()
        wake.acquire(most + 1000)
        main.postDelayed(enough, most)
        val mode = c.getSystemService(AudioManager::class.java).ringerMode // "do not disturb" is kept by Android itself
        try {
            if (mode == AudioManager.RINGER_MODE_NORMAL) {
                melody = RingtoneManager.getActualDefaultRingtoneUri(c, RingtoneManager.TYPE_RINGTONE)?.let { RingtoneManager.getRingtone(c, it) }?.also { it.audioAttributes = use } // none, if that is what the person has chosen
                again.run()
            }
            @Suppress("DEPRECATION") // the new one begins with Android 13
            if (mode != AudioManager.RINGER_MODE_SILENT) vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1000, 1000), 0), use)
        } catch (e: RuntimeException) {
            Log.w("lumbre", "ringing", e)
        }
    }

    fun stop() {
        main.removeCallbacks(again)
        main.removeCallbacks(enough)
        melody?.stop()
        melody = null
        vibrator?.cancel()
        if (wake.isHeld) wake.release()
    }
}
