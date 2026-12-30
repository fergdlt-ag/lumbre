package app.lumbre

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min

/** Local radio opening sounds, mono 16-bit PCM at the same rate as the voice. */
object Squelch {
    @JvmField val TALK = burst(76, 17)
    @JvmField val HEAR = burst(118, 41)

    private fun burst(ms: Int, seed: Long): ByteArray {
        val count = Voice.RATE * ms / 1000
        val pcm = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
        val noise = Random(seed)
        var low = 0.0
        var high = 0.0
        for (i in 0 until count) {
            // White noise through a narrow radio speaker, with a quick catch and a softer tail.
            val white = 2 * noise.nextDouble() - 1
            low += .24 * (white - low)
            high += .80 * (white - high)
            val t = i / (count - 1).toDouble()
            val gate = min(1.0, i / 32.0) * min(1.0, (1 - t) * 4)
            val crackle = .65 + .35 * cos(10 * PI * t) * exp(-4 * t)
            pcm.putShort((12000 * (high - low) * gate * crackle * (1 - .75 * t)).toInt().toShort())
        }
        return pcm.array()
    }

    /** Called only on a microphone worker. Bound the wait even if Android won't start the track. */
    @JvmStatic
    fun talk(volume: Int, headset: AudioDeviceInfo?): Boolean {
        if (volume <= 0) return false
        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(if (headset == null) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(Voice.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(TALK.size).build()
            try {
                if (headset != null && !track.setPreferredDevice(headset)) return false
                if (track.write(TALK, 0, TALK.size) != TALK.size) return false
                track.setVolume(volume / Loud.MOST.toFloat())
                track.play()
                val end = SystemClock.elapsedRealtime() + 250
                while (track.playbackHeadPosition < TALK.size / 2) {
                    if (SystemClock.elapsedRealtime() >= end) return false
                    SystemClock.sleep(4)
                }
                return true
            } finally {
                track.release()
            }
        } catch (e: RuntimeException) {
            Log.w("lumbre", "walkie sound", e)
            return false
        }
    }
}
