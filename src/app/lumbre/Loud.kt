package app.lumbre

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How loud Lumbre is, whatever the volume of the phone. Android has one volume for everything that plays, so while a voice
 * sounds we ask the music to wait, put our own volume, and leave everything as it was.
 * Loudspeaker and headphones each have their own: what is right on the table would hurt in the ear.
 */
object Loud {
    const val MOST = 10
    private const val MUSIC = AudioManager.STREAM_MUSIC
    private var users = 0
    private var quiet: AudioFocusRequest? = null

    private fun audio(c: Context) = c.getSystemService(AudioManager::class.java)

    /** Is the sound going to somebody's ears, or to a car? */
    @JvmStatic
    fun outside(c: Context) = audio(c).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        when (it.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            22, // USB headset
            23, // hearing aid
            26  // Bluetooth LE headset
            -> true
            else -> false
        }
    }

    @JvmStatic
    fun get(c: Context): Int = if (outside(c)) Vault.prefs(c).getInt("loud.ears", 4) else Vault.prefs(c).getInt("loud", 8)

    @JvmStatic
    @Synchronized
    fun set(c: Context, volume: Int) {
        Vault.prefs(c).edit().putInt(if (outside(c)) "loud.ears" else "loud", max(0, min(MOST, volume))).apply()
        if (users > 0) apply(c)
    }

    /** Before something sounds. Every "begin" needs its "end". */
    @JvmStatic
    @Synchronized
    fun begin(c: Context) {
        if (users++ > 0) return
        restore(c) // in case we were cut off last time
        val ask = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
        quiet = ask
        audio(c).requestAudioFocus(ask)
        Vault.prefs(c).edit().putInt("loud.before", audio(c).getStreamVolume(MUSIC)).putBoolean("loud.where", outside(c)).commit()
        apply(c)
    }

    @JvmStatic
    @Synchronized
    fun end(c: Context) {
        if (users == 0 || --users > 0) return
        restore(c)
        quiet?.let { audio(c).abandonAudioFocusRequest(it) }
    }

    private fun apply(c: Context) {
        val most = audio(c).getStreamMaxVolume(MUSIC)
        val v = get(c)
        val ours = if (v == 0) 0 else max(1, (v * most / MOST.toFloat()).roundToInt())
        Vault.prefs(c).edit().putInt("loud.ours", ours).commit()
        put(c, ours)
    }

    /** Gives the phone its volume back, unless somebody has changed it meanwhile, or the headphones have gone. */
    @JvmStatic
    @Synchronized
    fun restore(c: Context) {
        val p = Vault.prefs(c)
        val before = p.getInt("loud.before", -1)
        if (before < 0) return
        if (audio(c).getStreamVolume(MUSIC) == p.getInt("loud.ours", -1) && p.getBoolean("loud.where", false) == outside(c)) put(c, before)
        p.edit().remove("loud.before").commit()
    }

    private fun put(c: Context, volume: Int) {
        try {
            audio(c).setStreamVolume(MUSIC, volume, 0)
        } catch (e: SecurityException) {
            Log.w("lumbre", "volume", e) // "do not disturb" does not let us
        }
    }
}
