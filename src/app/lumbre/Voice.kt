package app.lumbre

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Microphone and loudspeaker, through the phone's own AMR-WB codec (24 kbit/s).
 * AMR-WB has a constant size per frame. That matters: with a variable-rate codec,
 * packet sizes alone can hint at what is being said, even when encrypted.
 */
object Voice {
    private const val CODEC = "audio/amr-wb"
    const val RATE = 16000
    private const val FRAME = 61 // 20 ms: 61 bytes coded, 640 raw
    const val PCM = 640

    /** How loud the voice is right now, 0 to 1. The fire and the animals follow it. */
    @Volatile
    @JvmField
    var level = 0f

    /** Bytes of a coded frame, by its kind. We ask for the best, but a phone may answer with another. */
    private val SIZES = intArrayOf(18, 24, 33, 37, 41, 47, 51, 59, 61, 6)

    /** Where sound comes from, or goes to: the phone, or a test. */
    fun interface Pcm {
        @Throws(IOException::class)
        fun move(raw: ByteArray, n: Int): Int
    }

    /** The sample that begins at this byte. */
    private fun sample(raw: ByteArray, i: Int) = ((raw[i].toInt() and 255) or (raw[i + 1].toInt() shl 8)).toShort().toInt()

    /** The loudest of these samples. */
    private fun top(raw: ByteArray, n: Int): Int {
        var top = 0
        for (i in 0 until n - 1 step 2) top = max(top, abs(sample(raw, i)))
        return top
    }

    // Android 8 has these only in Buffer. A ByteBuffer has to come in here to be taken for one.
    private fun window(b: Buffer, from: Int, size: Int) {
        b.position(from)
        b.limit(from + size)
    }

    private fun flip(b: Buffer) {
        b.flip()
    }

    private fun format(): MediaFormat {
        val f = MediaFormat.createAudioFormat(CODEC, RATE, 1)
        f.setInteger(MediaFormat.KEY_BIT_RATE, 23850)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM)
        return f
    }

    /** Android's own codec if it is there. Those of chip makers differ in small ways that nobody can test. */
    private fun codec(encoder: Boolean): MediaCodec {
        for (c in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (c.isEncoder != encoder || !c.name.startsWith("c2.android.") && !c.name.startsWith("OMX.google.")) continue
            if (c.supportedTypes.any { it.equals(CODEC, ignoreCase = true) }) return MediaCodec.createByCodecName(c.name)
        }
        return if (encoder) MediaCodec.createEncoderByType(CODEC) else MediaCodec.createDecoderByType(CODEC)
    }

    /** The microphone. If one way of opening it gives nothing but zeros, as on some phones, the next one is tried. */
    private class Mic : Pcm {
        var way = -1
        var gain = 1f
        private var nothing = 0
        private var loudest = 0f
        private var mic: AudioRecord? = null

        init {
            next()
        }

        private fun next() {
            val mono = AudioFormat.CHANNEL_IN_MONO
            val pcm16 = AudioFormat.ENCODING_PCM_16BIT
            while (++way < WAYS.size) {
                close()
                val m = AudioRecord(WAYS[way], RATE, mono, pcm16, max(PCM * 10, 2 * AudioRecord.getMinBufferSize(RATE, mono, pcm16)))
                mic = m
                if (m.state != AudioRecord.STATE_INITIALIZED) continue
                m.startRecording()
                nothing = 0
                return
            }
            if (mic?.state != AudioRecord.STATE_INITIALIZED) throw IOException("no microphone")
            nothing = Int.MIN_VALUE // the last one stays, whatever it gives
        }

        override fun move(raw: ByteArray, n: Int): Int {
            val got = mic!!.read(raw, 0, n)
            val top = top(raw, got)
            nothing = if (top == 0) nothing + 1 else Int.MIN_VALUE
            if (nothing == 15) next()
            // A quiet voice is made louder, up to four times, but silence is left alone.
            loudest = max(top.toFloat(), loudest * .99f)
            val want = if (loudest < 250) 1f else max(1f, min(4f, 18_000 / loudest))
            gain += (want - gain) * (if (want < gain) .5f else .05f)
            for (i in 0 until got - 1 step 2) {
                val v = max(-32_768, min(32_767, (sample(raw, i) * gain).roundToInt()))
                put(raw, i, v)
            }
            return got
        }

        fun close() {
            mic?.release()
        }

        private companion object {
            val WAYS = intArrayOf(MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        }
    }

    /** Records while the button is held, handing over a tenth of a second at a time. */
    @JvmStatic
    @Throws(IOException::class)
    fun record(held: BooleanSupplier, out: Consumer<ByteArray>) {
        val mic = Mic()
        try {
            encode(mic, held, out)
        } finally {
            level = 0f
            mic.close()
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun encode(from: Pcm, held: BooleanSupplier, out: Consumer<ByteArray>) {
        var chunk = ByteArray(Packet.CHUNK)
        var filled = 0
        frames(from, held) {
            it.copyInto(chunk, filled)
            filled += FRAME
            if (filled == chunk.size) {
                out.accept(chunk)
                chunk = ByteArray(Packet.CHUNK)
                filled = 0
            }
        }
        if (filled > 0) out.accept(chunk) // the rest stays zero, which the player skips
    }

    /** Every 20 ms one coded frame, each in a place of 61 bytes, so all packets are alike. */
    @Throws(IOException::class)
    fun frames(from: Pcm, held: BooleanSupplier, out: Consumer<ByteArray>) {
        val codec = codec(true)
        try {
            codec.configure(format(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val raw = ByteArray(PCM)
            var time = 0L
            var deadline = Long.MAX_VALUE
            while (System.nanoTime() < deadline) {
                val i = if (deadline == Long.MAX_VALUE) codec.dequeueInputBuffer(20_000) else -1
                if (i >= 0) {
                    val n = if (held.asBoolean) from.move(raw, PCM) else 0
                    if (n > 0) {
                        measure(raw, n)
                        codec.getInputBuffer(i)!!.put(raw, 0, n)
                        codec.queueInputBuffer(i, 0, n, time, 0)
                        time += 20_000
                    } else {
                        codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        deadline = System.nanoTime() + 500_000_000L
                    }
                }
                while (true) {
                    val o = codec.dequeueOutputBuffer(info, 5_000)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (o < 0) continue // news about the format, not sound
                    val b = codec.getOutputBuffer(o)!!
                    window(b, info.offset, info.size)
                    val sound = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                    while (sound && b.hasRemaining()) {
                        val size = length(b.get(b.position()))
                        if (size > b.remaining()) break
                        out.accept(ByteArray(FRAME).also { b.get(it, 0, size) })
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) deadline = 0
                }
            }
        } finally {
            codec.release()
        }
    }

    /** Turns one frame after the other into sound: for a call, where nothing may wait. */
    class Live : AutoCloseable {
        private val codec = codec(false)
        private val info = MediaCodec.BufferInfo()
        private var time = 0L
        private var last = ByteArray(PCM)

        init {
            codec.configure(format(), null, null, 0)
            codec.start()
        }

        /** 20 ms of sound. Without a frame, the last ones again and ever softer: that is heard less than a hole. */
        fun next(frame: ByteArray?): ByteArray {
            val size = if (frame == null) 0 else length(frame[0])
            if (frame == null || size > FRAME || frame[0].toInt() and 4 == 0) {
                for (i in 0 until PCM step 2) put(last, i, sample(last, i) * 7 / 10)
                return last
            }
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
                codec.getInputBuffer(i)!!.put(frame, 0, size)
                codec.queueInputBuffer(i, 0, size, time, 0)
                time += 20_000
            }
            for (k in 0 until 4) { // news about the format may come first
                val o = codec.dequeueOutputBuffer(info, 15_000)
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                if (o < 0) continue
                val b = codec.getOutputBuffer(o)!!
                window(b, info.offset, info.size)
                last = ByteArray(PCM)
                b.get(last, 0, min(PCM, info.size))
                codec.releaseOutputBuffer(o, false)
                break
            }
            return last
        }

        override fun close() = codec.release()
    }

    private fun put(raw: ByteArray, i: Int, v: Int) {
        raw[i] = v.toByte()
        raw[i + 1] = (v shr 8).toByte()
    }

    /** The size of a frame that begins like this, or a huge one if none does. */
    private fun length(head: Byte): Int {
        val kind = head.toInt() shr 3 and 15
        return if (head.toInt() and 0x83 == 0 && kind < SIZES.size) SIZES[kind] else Int.MAX_VALUE
    }

    /** Add the hiss once, at the first decoded sound. Empty turns stay silent. */
    @JvmStatic
    fun withOpening(speaker: Pcm): Pcm {
        var first = true
        return Pcm { raw, n ->
            if (first && n > 0) {
                first = false
                speaker.move(Squelch.HEAR, Squelch.HEAR.size)
            }
            speaker.move(raw, n)
        }
    }

    /** Plays one message, then a soft two-note "over". Waits whenever pause says so. */
    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun play(ear: Ear, incoming: Boolean, pause: BooleanSupplier, stop: BooleanSupplier) {
        try {
            Speaker().use {
                decode(ear, pause, stop, if (incoming) withOpening(it) else it)
                if (it.written != 0 && !stop.asBoolean && !pause.asBoolean) {
                    level = 0f
                    val over = over()
                    it.move(over, over.size)
                }
            }
        } finally {
            level = 0f
        }
    }

    /** Only the two notes. */
    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun notes() {
        val over = over()
        Speaker().use { it.move(over, over.size) }
    }

    private class Speaker : Pcm, AutoCloseable {
        private val size = max(PCM * 10, 2 * AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT))
        private val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(size).build()
        var written = 0
        private var heard = -1

        init {
            if (track.state != AudioTrack.STATE_INITIALIZED) throw IOException("no loudspeaker")
            track.play()
        }

        override fun move(raw: ByteArray, n: Int): Int {
            val done = track.write(raw, 0, n)
            if (done < 0) throw IOException("loudspeaker $done")
            written += done / 2
            return done
        }

        /** Waits until the last of it has been heard. */
        fun finish(): Int {
            if (heard >= 0) return heard
            track.write(ByteArray(size), 0, size) // silence pushes the last words out, and starts the player if they were very few
            for (k in 0 until 100) {
                heard = track.playbackHeadPosition
                if (heard >= written) break
                Thread.sleep(20)
            }
            return heard
        }

        override fun close() {
            try {
                finish()
                Thread.sleep(80) // what is still inside the phone
            } finally {
                track.release()
            }
        }
    }

    @JvmStatic
    @Throws(IOException::class, InterruptedException::class)
    fun decode(ear: Ear, pause: BooleanSupplier, stop: BooleanSupplier, out: Pcm) {
        val codec = codec(false)
        try {
            codec.configure(format(), null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var time = 0L
            while (true) {
                val chunk = ear.take() ?: break
                while (pause.asBoolean) Thread.sleep(50)
                if (stop.asBoolean) break
                for (f in 0 until Packet.CHUNK step FRAME) {
                    val size = length(chunk[f])
                    if (size > FRAME || chunk[f].toInt() and 4 == 0) continue // the empty rest of the last packet
                    var i = codec.dequeueInputBuffer(20_000)
                    while (i < 0) {
                        drain(codec, info, out, 0)
                        i = codec.dequeueInputBuffer(20_000)
                    }
                    codec.getInputBuffer(i)!!.put(chunk, f, size)
                    codec.queueInputBuffer(i, 0, size, time, 0)
                    time += 20_000
                    drain(codec, info, out, 0)
                }
            }
            val i = codec.dequeueInputBuffer(200_000)
            if (i >= 0) codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            for (k in 0 until 50) if (drain(codec, info, out, 20_000)) break
        } finally {
            codec.release()
        }
    }

    /** Sound as nearly every device and browser plays it, in some 4 kB a second. */
    @JvmStatic
    @Throws(IOException::class)
    fun aac(raw: ByteArray, file: File) {
        val out = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            f.setInteger(MediaFormat.KEY_BIT_RATE, 32_000)
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var at = 0
            var track = -1
            var fed = false
            var quiet = System.nanoTime()
            while (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0) {
                if (System.nanoTime() - quiet > 5_000_000_000L) throw IOException("the encoder says nothing")
                val i = if (fed) -1 else codec.dequeueInputBuffer(5_000)
                if (i >= 0) {
                    val b = codec.getInputBuffer(i)!!
                    val n = min(b.remaining(), raw.size - at) and 1.inv()
                    b.put(raw, at, n)
                    fed = n == 0
                    codec.queueInputBuffer(i, 0, n, at / 2 * 1_000_000L / RATE, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    at += n
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = out.addTrack(codec.outputFormat)
                    out.start()
                }
                if (o < 0) {
                    info.flags = 0
                    continue
                }
                quiet = System.nanoTime()
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) out.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                codec.releaseOutputBuffer(o, false)
            }
            out.stop()
        } catch (e: IllegalStateException) {
            throw IOException(e)
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        } finally {
            codec.release()
            out.release()
        }
    }

    /** Moves decoded sound on. True once the last of it has gone. */
    private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, out: Pcm, wait: Long): Boolean {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, wait)
            if (o == MediaCodec.INFO_TRY_AGAIN_LATER) return false
            if (o < 0) continue // news about the format, not sound
            val raw = ByteArray(info.size)
            val b = codec.getOutputBuffer(o)!!
            window(b, info.offset, info.size)
            b.get(raw)
            codec.releaseOutputBuffer(o, false)
            if (raw.isNotEmpty()) measure(raw, raw.size)
            out.move(raw, raw.size)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
        }
    }

    /**
     * Plays two notes, records three seconds and plays them twice: as they were, and as the family would hear them.
     * Says in one line what happened at each step, so that a silent phone can be understood from afar.
     */
    @JvmStatic
    fun check(speakNow: Runnable): String {
        val s = StringBuilder()
        try {
            val over = over()
            val a = Speaker()
            a.move(over, over.size)
            s.append("notes ${a.finish()}/${a.written}")
            a.close()
            speakNow.run()
            val raw = ByteBuffer.allocate(150 * PCM)
            val mic = Mic()
            val b = ByteArray(PCM)
            while (raw.hasRemaining()) {
                val n = mic.move(b, PCM)
                if (n <= 0) break
                measure(b, n)
                raw.put(b, 0, min(n, raw.remaining()))
            }
            s.append(" · mic ${mic.way} x${(mic.gain * 10).roundToInt() / 10f} ${raw.position() / PCM} frames ${peak(raw.array(), raw.position())}")
            mic.close()
            level = 0f
            val c = Speaker()
            c.move(raw.array(), raw.position())
            s.append(" · plain ${c.finish()}/${c.written}")
            c.close()
            val length = raw.position()
            flip(raw)
            val ear = Ear(null)
            var n = 0
            var kind = ""
            encode({ x, most ->
                val k = min(most, raw.remaining())
                raw.get(x, 0, k)
                k
            }, { true }, { x ->
                if (n == 1) kind = "${x[0].toInt() shr 3 and 15}"
                ear.offer(n++, x)
            })
            ear.over(n)
            val heard = ByteArrayOutputStream()
            val d = Speaker()
            decode(ear, { false }, { false }, { x, k ->
                heard.write(x, 0, k)
                d.move(x, k)
            })
            s.append(" · coded $n kind $kind of ${length / PCM} · decoded ${heard.size() / PCM} ${peak(heard.toByteArray(), heard.size())} ${d.finish()}/${d.written}")
            d.close()
        } catch (e: Exception) {
            s.append(" · ").append(e)
        }
        level = 0f
        return s.toString()
    }

    private fun peak(raw: ByteArray, n: Int) = "${top(raw, n) * 100 / 32_768}%"

    private fun measure(raw: ByteArray, n: Int) {
        var sum = 0.0
        for (i in 0 until n - 1 step 2) {
            val s = sample(raw, i) / 32768.0
            sum += s * s
        }
        val now = min(1.0, 5 * sqrt(sum / (n / 2 + 1))).toFloat()
        level = max(now, level * .8f)
    }

    private fun over(): ByteArray {
        val half = RATE / 11
        val b = ByteBuffer.allocate(half * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until half * 2) {
            val fade = sin(PI * (i % half) / half)
            b.putShort((3500 * fade * sin(2 * PI * (if (i < half) 587 else 880) * i / RATE)).toInt().toShort())
        }
        return b.array()
    }
}
