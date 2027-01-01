package app.lumbre

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as Speaker
import android.util.Log
import java.util.Locale
import kotlin.math.abs

/**
 * Says a few words into headphones, with the speech of Android: a voice that is on this phone already and needs no internet. What speaks is another app,
 * so it gets the words and nothing else. It never opens the microphone. When it may speak, and when it must stop, is decided by Mouth.
 */
class Teller(context: Context) : Mouth.Sound {
    private val c = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = c.getSystemService(AudioManager::class.java)
    private val how = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val mouth = Mouth(this)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(how)
        .setOnAudioFocusChangeListener({ if (it < 0) mouth.hush() }, main).build()
    private val wake = c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumbre:teller").also { it.setReferenceCounted(false) }

    /** Null while the engine wakes up. */
    var able: Boolean? = null
        private set
    private var number = 0      // of the phrase
    private var since = 0L      // when it began
    private var then: (() -> Unit)? = null // after this phrase there is no other
    private var closed = false

    /** Android says so before the sound would go on in the loudspeaker. */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = mouth.hush()
    }

    private val watch = object : Runnable {
        override fun run() {
            if (!mouth.watch()) return
            if (SystemClock.elapsedRealtime() - since > LONGEST) mouth.hush() // the engine has forgotten us
            else main.postDelayed(this, 100)
        }
    }

    private val engine = TextToSpeech(c) { ok -> main.post { ready(ok == TextToSpeech.SUCCESS) } }

    init {
        c.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) // only Android can send it
    }

    private fun ready(ok: Boolean) {
        if (closed) return
        able = ok && try {
            val tongue = Locale.forLanguageTag(c.getString(R.string.tongue))
            val here = c.resources.configuration.locales[0]
            val best = engine.voices.orEmpty().filter { same(it, tongue) }.maxByOrNull { (if (near(it, here)) 10_000 else 0) + it.quality }
            engine.setAudioAttributes(how)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = over(id)
                @Deprecated("but it has to be there") override fun onError(id: String?) = over(id)
                override fun onError(id: String?, code: Int) = over(id)
            })
            best != null && engine.setVoice(best) == TextToSpeech.SUCCESS
        } catch (e: RuntimeException) { // there are many engines
            Log.w("lumbre", "teller", e)
            false
        }
        heard() // the headphones of now are those that are meant
    }

    /** On this phone, and in the language of our words. Some engines say "spa" and others "es". */
    private fun same(v: Speaker, tongue: Locale) = !v.isNetworkConnectionRequired && v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true &&
        try { v.locale.isO3Language == tongue.isO3Language } catch (e: RuntimeException) { false }

    private fun near(v: Speaker, here: Locale) = try { v.locale.isO3Country == here.isO3Country } catch (e: RuntimeException) { false }

    private fun over(id: String?) {
        main.post {
            if (id == "$number") {
                mouth.said()
                quiet()
            }
        }
    }

    fun say(text: String) = mouth.say(text)

    /** And then nothing else. What comes after it comes in any case, also if it was not said. */
    fun last(text: String, then: () -> Unit) {
        this.then = then
        if (!mouth.say(text)) close()
    }

    fun heard() = mouth.heard()

    /** The name of the headphones to which we keep, if there are any. */
    fun where() = mouth.where

    override fun ears(): String? = if (able != true || closed) null else try {
        routed()?.let { if (it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) c.getString(R.string.shadow_voice_cable) else it.productName.toString() }
    } catch (e: RuntimeException) {
        null
    }

    /** Where the sound would go, if that is one thing only and may be in somebody's ears. Older Androids do not say it: there only what is certain. */
    @Suppress("DEPRECATION")
    private fun routed(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= 33) return audio.getAudioDevicesForAttributes(how).singleOrNull()?.takeIf { Loud.ears(it.type) }
        val there = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val air = there.filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        if (air.isNotEmpty() && audio.isBluetoothA2dpOn) return air.singleOrNull()
        return there.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES }
    }

    override fun busy(): Boolean = audio.mode != AudioManager.MODE_NORMAL || Radio.on?.let { it.recording || it.speaking != null || it.air != null } == true

    override fun play(text: String) {
        since = SystemClock.elapsedRealtime()
        wake.acquire(LONGEST) // the walk may be over already, and the screen off
        val ok = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED &&
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "${++number}") == TextToSpeech.SUCCESS
        if (ok) main.postDelayed(watch, 100)
        else {
            mouth.said()
            quiet()
        }
    }

    override fun hush() {
        engine.stop()
        quiet()
    }

    private fun quiet() {
        main.removeCallbacks(watch)
        audio.abandonAudioFocusRequest(focus)
        if (wake.isHeld) wake.release()
        if (then != null) close()
    }

    fun close() {
        if (closed) return
        closed = true
        mouth.hush()
        c.unregisterReceiver(noisy)
        engine.shutdown()
        then?.invoke()
    }

    companion object {
        private const val LONGEST = 15_000L

        fun wanted(c: Context) = Vault.prefs(c).getBoolean("shadow.voice", false)

        fun want(c: Context, yes: Boolean) = Vault.prefs(c).edit().putBoolean("shadow.voice", yes).apply()

        /** How far ahead, as one says it aloud. The same seconds as on the screen. */
        fun gap(c: Context, s: Double): String = if (abs(s) < 2) c.getString(R.string.shadow_level) else c.getString(if (s > 0) R.string.shadow_say_ahead else R.string.shadow_say_behind, time(c, s))

        /** Twelve seconds, and not "12 s". */
        fun time(c: Context, s: Double): String {
            val n = Math.round(abs(s)).toInt()
            val all = listOf(Measure(n / 3600, MeasureUnit.HOUR), Measure(n / 60 % 60, MeasureUnit.MINUTE), Measure(n % 60, MeasureUnit.SECOND)).filter { it.number.toInt() > 0 }
            return MeasureFormat.getInstance(Locale.forLanguageTag(c.getString(R.string.tongue)), MeasureFormat.FormatWidth.WIDE).formatMeasures(*all.ifEmpty { listOf(Measure(0, MeasureUnit.SECOND)) }.toTypedArray())
        }
    }
}
