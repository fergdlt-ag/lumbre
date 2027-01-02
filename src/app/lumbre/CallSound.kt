package app.lumbre

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.util.Log
import java.io.IOException
import kotlin.math.max

/**
 * The microphone and the loudspeaker of one call. Two threads, each at the pace of its sound: every 20 ms one frame goes out and one comes in.
 * The microphone is open only while "capture" says so, and before each piece goes out "may" is asked again. With it closed, silence goes out at the same pace.
 */
class CallSound(private val wire: Wire, private val may: () -> Boolean, private val broken: () -> Unit) {
    @Volatile var capture = false
    @Volatile var play = false
    @Volatile private var over = false

    fun start() {
        Thread({ go { say() } }, "call-out").start()
        Thread({ go { hear() } }, "call-in").start()
    }

    fun stop() {
        over = true
    }

    private fun go(what: () -> Unit) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            what()
        } catch (e: Exception) {
            Log.w("lumbre", "sound of a call", e)
            if (!over) broken()
        }
    }

    // ---------------------------------------------------------------- what we say

    private fun say() {
        val mic = Mic()
        try {
            Voice.frames(mic, { !over }, { wire.say(it) })
        } finally {
            mic.close()
        }
    }

    private inner class Mic : Voice.Pcm {
        private var mic: AudioRecord? = null
        private val helpers = ArrayList<AudioEffect>()
        private var next = System.nanoTime()

        override fun move(raw: ByteArray, n: Int): Int {
            if (capture && mic == null && may()) open()
            if (mic != null && !(capture && may())) close()
            val m = mic
            if (m != null) {
                var got = 0
                while (got < n) {
                    val k = m.read(raw, got, n - got)
                    if (k <= 0) throw IOException("microphone $k")
                    got += k
                }
                next = System.nanoTime()
            } else {
                next += 20_000_000
                val wait = (next - System.nanoTime()) / 1_000_000
                if (wait > 0) Thread.sleep(wait)
            }
            if (m == null || !may()) raw.fill(0)
            return n
        }

        private fun open() {
            val mono = AudioFormat.CHANNEL_IN_MONO
            val pcm = AudioFormat.ENCODING_PCM_16BIT
            val m = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, Voice.RATE, mono, pcm, max(Voice.PCM * 4, AudioRecord.getMinBufferSize(Voice.RATE, mono, pcm)))
            mic = m
            if (m.state != AudioRecord.STATE_INITIALIZED) throw IOException("no microphone")
            // Most phones do this by themselves for a call. Where they do not, this asks for it.
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(m.audioSessionId)?.let { it.enabled = true; helpers.add(it) }
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(m.audioSessionId)?.let { it.enabled = true; helpers.add(it) }
            m.startRecording() // and if it is no longer wanted, the next look closes it
        }

        fun close() {
            for (h in helpers) h.release()
            helpers.clear()
            mic?.release()
            mic = null
            next = System.nanoTime()
        }
    }

    // ---------------------------------------------------------------- what they say

    private fun hear() {
        val mono = AudioFormat.CHANNEL_OUT_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val b = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Voice.RATE).setEncoding(pcm).setChannelMask(mono).build())
            .setBufferSizeInBytes(max(Voice.PCM * 3, AudioTrack.getMinBufferSize(Voice.RATE, mono, pcm))) // what waits here is heard late
        b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        val track = b.build()
        try {
            if (track.state != AudioTrack.STATE_INITIALIZED) throw IOException("no loudspeaker")
            track.play()
            Voice.Live().use { codec ->
                while (!over) {
                    val sound = codec.next(wire.sound.take())
                    if (!play) sound.fill(0)
                    val done = track.write(sound, 0, sound.size) // waits until there is room: that is our clock
                    if (done < 0) throw IOException("loudspeaker $done")
                }
            }
        } finally {
            track.release()
        }
    }
}
