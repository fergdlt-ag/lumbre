package app.lumbre

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import java.io.IOException
import java.util.TreeSet
import kotlin.math.max

/**
 * Android 12+. One explicit grant, one outing, one Bluetooth communication device.
 * Media keys are requests, never proof that the wearer pressed a particular earbud.
 */
class Headset(private val radio: Radio, @JvmField val trip: Item, private val device: AudioDeviceInfo) : AudioDeviceCallback() {
    private val hearth = radio.hearth
    private val due = hearth.outings.walk(trip).due
    private val audio = radio.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val group = trip.list.filterTo(TreeSet<Int>()) { it != hearth.me }
    private val session = MediaSession(radio, "Lumbre outing")
    private val buttons = Buttons(SystemClock.elapsedRealtime())
    private val expire = Runnable { close() }
    private val timeout = Runnable { finish() }
    @Volatile private var sending = false
    private var deadline = 0L
    private var routing = false

    // Also called under the hearth lock immediately before creating a voice.
    fun current(): Boolean {
        synchronized(hearth) {
            if (radio.headset !== this || radio.hearth !== hearth || hearth.outings.outing() !== trip || group.isEmpty() || radio.now() >= due) return false
            if (group.any { hearth.tribe.get(it)?.gone != false }) return false
            return !trip.family || hearth.tribe.people().size == group.size + 1
        }
    }

    private fun connected(): Boolean {
        val d = find(audio)
        val nm = radio.getSystemService(NotificationManager::class.java)
        return d != null && d.id == device.id && nm.areNotificationsEnabled() &&
            nm.getNotificationChannel("still").importance != NotificationManager.IMPORTANCE_NONE &&
            radio.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    fun start() {
        if (!current() || !connected()) {
            close()
            return
        }
        audio.registerAudioDeviceCallback(this, main)
        session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 0, 0f)
            .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP).build())
        session.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                if (radio.headset !== this@Headset || intent.action != Intent.ACTION_MEDIA_BUTTON) return false
                val e = key(intent)
                if (e == null || e.action != KeyEvent.ACTION_DOWN || e.repeatCount != 0 || e.isCanceled) return true
                val uid = session.currentControllerInfo.uid
                // KeyEvent uses uptime, which stops in deep sleep. The confirmation must expire even asleep.
                val now = SystemClock.elapsedRealtime()
                val age = SystemClock.uptimeMillis() - e.eventTime
                when (buttons.command(uid, e.keyCode, now - age, now, sending)) {
                    Buttons.END -> finish()
                    Buttons.CONFIRM -> if (!beep(main, ToneGenerator.TONE_PROP_BEEP)) buttons.reset()
                    Buttons.BEGIN -> begin()
                }
                return true
            }

            override fun onStop() = close()

            override fun onPause() = finish()
        }, main)
        session.isActive = true
        main.postDelayed(expire, max(1, due - radio.now()))
        beep(main, ToneGenerator.TONE_PROP_ACK)
    }

    class Buttons(start: Long) {
        private var last = -10000L
        private var confirm = -10000L
        private var ready = 0L
        private var firstKey = 0
        private var firstUid = 0

        init {
            cooldown(start)
        }

        fun cooldown(now: Long) {
            reset()
            ready = now + 5000
        }

        fun reset() {
            confirm = -10000
        }

        fun command(uid: Int, key: Int, at: Long, now: Long, live: Boolean): Int {
            // Android system and the Bluetooth stack. Ignore other media controllers.
            if (uid != 1000 && uid != 1002 || at > now || now - at > 1500 || at < ready || at - last < 300) return 0
            val toggle = key == KeyEvent.KEYCODE_HEADSETHOOK || key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            val play = key == KeyEvent.KEYCODE_MEDIA_PLAY
            if (!toggle && !play && key != KeyEvent.KEYCODE_MEDIA_PAUSE && key != KeyEvent.KEYCODE_MEDIA_STOP) return 0
            last = at
            // Neither PLAY nor TOGGLE proves intent. A single auto-resume, a burst
            // of key repeats or two different controls must never start the mic.
            val gap = at - confirm
            reset()
            if (live) return END
            if (!toggle && !play) return 0
            if (gap < 750) return 0
            if (gap <= 3000 && uid == firstUid && key == firstKey) return BEGIN
            firstKey = key
            firstUid = uid
            confirm = at
            return CONFIRM
        }

        companion object {
            const val BEGIN = 1
            const val END = 2
            const val CONFIRM = 3
        }
    }

    override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) {
        if (radio.headset !== this) return
        if (!connected()) close()
        else if (!sending) buttons.cooldown(SystemClock.elapsedRealtime())
    }

    override fun onAudioDevicesRemoved(gone: Array<AudioDeviceInfo>) {
        buttons.reset()
        if (gone.any { it.id == device.id }) close()
    }

    fun check() {
        if (!current()) close()
    }

    private fun begin() {
        if (!current() || !connected()) {
            close()
            return
        }
        if (routing || radio.recording || audio.mode != AudioManager.MODE_NORMAL || audio.isMicrophoneMute || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return
        try {
            routing = true
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            if (!audio.setCommunicationDevice(device)) {
                close()
                return
            }
            deadline = SystemClock.elapsedRealtime() + 15000
            sending = true
            radio.recording = true
            radio.headsetChanged()
            if (!sending) {
                radio.recording = false
                return
            }
            main.postDelayed(timeout, 15000)
            Thread({ transmit() }, "headset").start()
        } catch (e: RuntimeException) {
            close()
        }
    }

    private fun routed(): Boolean {
        val d = audio.communicationDevice
        return d != null && d.id == device.id && audio.mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun transmit() {
        var failed = false
        try {
            record()
        } catch (e: Exception) {
            failed = true
            Log.w("lumbre", "headset", e)
        } finally {
            main.post {
                finish()
                radio.recording = false
                if (failed) close()
                else if (radio.headset === this) beep(main, ToneGenerator.TONE_PROP_NACK)
                radio.headsetChanged()
            }
        }
    }

    /** What they say, from the moment the route is there until it is gone. Or nothing, if they thought better of it meanwhile. */
    private fun record() {
        val until = SystemClock.elapsedRealtime() + 3000
        while (sending && !routed() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(40)
        if (!sending) return
        if (!routed()) throw IOException("Bluetooth unavailable")
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, Voice.RATE, mono, pcm, max(6400, 2 * AudioRecord.getMinBufferSize(Voice.RATE, mono, pcm)))
        try {
            if (!sending) return
            mic.startRecording()
            val got = mic.read(ByteArray(640), 0, 640)
            val input = mic.routedDevice
            if (got <= 0 || input == null || !wireless(input) || !routed()) throw IOException("No headset microphone")
            if (!live() || !current()) return
            speak(mic, input.id)
        } finally {
            mic.release()
        }
    }

    private fun speak(mic: AudioRecord, source: Int) {
        if (!Squelch.talk(Loud.get(radio), device)) throw IOException("No start signal")
        // The route check already opened the headset mic. Drop audio buffered during the cue.
        if (mic.read(ByteArray(6400), 0, 6400, AudioRecord.READ_NON_BLOCKING) < 0 || !routed()) throw IOException("Headset route lost during start signal")
        val voice = synchronized(hearth) {
            if (!live() || !current()) return
            hearth.speak(if (trip.family) emptySet() else group)
        } ?: return
        main.post { if (live() && current()) radio.listen(true) }
        val stream = Keys.random(16)
        var pieces = 0
        try {
            Voice.encode({ raw, size -> read(mic, source, raw, size) }, { live() }, { chunk -> hearth.piece(voice, pieces++, chunk, stream) })
        } finally {
            Voice.level = 0f
            hearth.over(voice, pieces, stream)
        }
    }

    fun live() = sending && SystemClock.elapsedRealtime() < deadline && radio.now() < due

    private fun read(mic: AudioRecord, source: Int, raw: ByteArray, size: Int): Int {
        val n = mic.read(raw, 0, size)
        if (!live()) return 0
        if (n <= 0 || mic.routedDevice?.id != source || !routed()) throw IOException("Headset route lost")
        return n
    }

    fun finish() {
        buttons.reset()
        sending = false
        main.removeCallbacks(timeout)
        if (routing) {
            routing = false
            try {
                audio.clearCommunicationDevice()
                audio.mode = AudioManager.MODE_NORMAL
            } catch (e: RuntimeException) {
                Log.w("lumbre", "audio route", e)
            }
        }
    }

    fun close() {
        if (radio.headset !== this) return
        radio.headset = null
        finish()
        main.removeCallbacks(expire)
        audio.unregisterAudioDeviceCallback(this)
        session.release()
        radio.headsetChanged()
    }

    companion object {
        /** The only one there is. With two of them, none: never guess which one the wearer meant. */
        @JvmStatic
        fun find(audio: AudioManager): AudioDeviceInfo? = audio.availableCommunicationDevices.filter { wireless(it) }.singleOrNull()

        private fun wireless(d: AudioDeviceInfo) = d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || d.type == AudioDeviceInfo.TYPE_BLE_HEADSET

        @Suppress("DEPRECATION") // the other way needs Android 13
        private fun key(intent: Intent): KeyEvent? = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)

        /** Separate foreground-only diagnostic. It never has a Radio or an AudioRecord. */
        @JvmStatic
        fun probe(activity: Activity, dialog: AlertDialog): MediaSession {
            val probe = MediaSession(activity, "Lumbre key test")
            probe.setCallback(object : MediaSession.Callback() {
                private var count = 0

                override fun onMediaButtonEvent(intent: Intent): Boolean {
                    val e = key(intent)
                    if (e != null && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0)
                        dialog.setMessage(activity.getString(R.string.buds_test_help) + "\n\n${++count} · " + KeyEvent.keyCodeToString(e.keyCode).replace("KEYCODE_", ""))
                    return true
                }
            })
            probe.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 0, 0f).setActions(PlaybackState.ACTION_PLAY_PAUSE).build())
            probe.isActive = true
            beep(Handler(Looper.getMainLooper()), ToneGenerator.TONE_PROP_BEEP)
            return probe
        }

        private fun beep(main: Handler, sound: Int): Boolean = try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 65)
            val played = tone.startTone(sound, 180)
            main.postDelayed({ tone.release() }, 300)
            played
        } catch (e: RuntimeException) {
            false
        }
    }
}
