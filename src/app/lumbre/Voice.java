package app.lumbre;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import java.io.IOException;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Microphone and loudspeaker, through the phone's own AMR-WB codec (24 kbit/s).
 * AMR-WB has a constant size per frame. That matters: with a variable-rate codec,
 * packet sizes alone can hint at what is being said, even when encrypted.
 */
final class Voice {
    private static final String CODEC = "audio/amr-wb";
    static final int RATE = 16000;
    private static final int FRAME = 61, PCM = 640; // 20 ms: 61 bytes coded, 640 raw

    /** How loud the voice is right now, 0 to 1. The fire and the animals follow it. */
    static volatile float level;

    /** Bytes of a coded frame, by its kind. We ask for the best, but a phone may answer with another. */
    private static final int[] SIZES = {18, 24, 33, 37, 41, 47, 51, 59, 61, 6};

    /** Where sound comes from, or goes to: the phone, or a test. */
    interface Pcm {
        int move(byte[] raw, int n) throws IOException;
    }

    private static MediaFormat format() {
        MediaFormat f = MediaFormat.createAudioFormat(CODEC, RATE, 1);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 23850);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM);
        return f;
    }

    /** Android's own codec if it is there. Those of chip makers differ in small ways that nobody can test. */
    private static MediaCodec codec(boolean encoder) throws IOException {
        for (MediaCodecInfo c : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (c.isEncoder() != encoder || !c.getName().startsWith("c2.android.") && !c.getName().startsWith("OMX.google.")) continue;
            for (String t : c.getSupportedTypes()) if (t.equalsIgnoreCase(CODEC)) return MediaCodec.createByCodecName(c.getName());
        }
        return encoder ? MediaCodec.createEncoderByType(CODEC) : MediaCodec.createDecoderByType(CODEC);
    }

    /** The microphone. If one way of opening it gives nothing but zeros, as on some phones, the next one is tried. */
    private static final class Mic implements Pcm {
        private static final int[] WAYS = {MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.VOICE_COMMUNICATION};
        private int way = -1, nothing;
        private float gain = 1, loudest;
        private AudioRecord mic;

        Mic() throws IOException {
            next();
        }

        private void next() throws IOException {
            int in = AudioFormat.CHANNEL_IN_MONO, pcm16 = AudioFormat.ENCODING_PCM_16BIT;
            while (++way < WAYS.length) {
                close();
                mic = new AudioRecord(WAYS[way], RATE, in, pcm16, Math.max(PCM * 10, 2 * AudioRecord.getMinBufferSize(RATE, in, pcm16)));
                if (mic.getState() != AudioRecord.STATE_INITIALIZED) continue;
                mic.startRecording();
                nothing = 0;
                return;
            }
            if (mic == null || mic.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("no microphone");
            nothing = Integer.MIN_VALUE; // the last one stays, whatever it gives
        }

        @Override
        public int move(byte[] raw, int n) throws IOException {
            int got = mic.read(raw, 0, n), top = 0;
            for (int i = 0; i + 1 < got; i += 2) top = Math.max(top, Math.abs((short) (raw[i] & 255 | raw[i + 1] << 8)));
            nothing = top == 0 ? nothing + 1 : Integer.MIN_VALUE;
            if (nothing == 15) next();
            // A quiet voice is made louder, up to four times, but silence is left alone.
            loudest = Math.max(top, loudest * .99f);
            float want = loudest < 250 ? 1 : Math.max(1, Math.min(4, 18_000 / loudest));
            gain += (want - gain) * (want < gain ? .5f : .05f);
            for (int i = 0; i + 1 < got; i += 2) {
                int v = Math.max(-32_768, Math.min(32_767, Math.round((short) (raw[i] & 255 | raw[i + 1] << 8) * gain)));
                raw[i] = (byte) v;
                raw[i + 1] = (byte) (v >> 8);
            }
            return got;
        }

        void close() {
            if (mic != null) mic.release();
        }
    }

    /** Records while the button is held, handing over a tenth of a second at a time. */
    static void record(BooleanSupplier held, Consumer<byte[]> out) throws IOException {
        Mic mic = new Mic();
        try {
            encode(mic, held, out);
        } finally {
            level = 0;
            mic.close();
        }
    }

    static void encode(Pcm in, BooleanSupplier held, Consumer<byte[]> out) throws IOException {
        MediaCodec codec = codec(true);
        try {
            codec.configure(format(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] raw = new byte[PCM], chunk = new byte[Packet.CHUNK];
            int filled = 0;
            long time = 0, deadline = Long.MAX_VALUE;
            while (System.nanoTime() < deadline) {
                int i = deadline == Long.MAX_VALUE ? codec.dequeueInputBuffer(20_000) : -1;
                if (i >= 0) {
                    int n = held.getAsBoolean() ? in.move(raw, PCM) : 0;
                    if (n > 0) {
                        measure(raw, n);
                        codec.getInputBuffer(i).put(raw, 0, n);
                        codec.queueInputBuffer(i, 0, n, time, 0);
                        time += 20_000;
                    } else {
                        codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        deadline = System.nanoTime() + 500_000_000L;
                    }
                }
                for (int o; (o = codec.dequeueOutputBuffer(info, 5_000)) != MediaCodec.INFO_TRY_AGAIN_LATER; ) {
                    if (o < 0) continue; // news about the format, not sound
                    ByteBuffer b = codec.getOutputBuffer(o);
                    ((Buffer) b).position(info.offset); // the cast keeps Android 8 happy
                    ((Buffer) b).limit(info.offset + info.size);
                    boolean sound = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0;
                    while (sound && b.hasRemaining()) {
                        int size = size(b.get(b.position()));
                        if (size > b.remaining()) break;
                        b.get(chunk, filled, size); // each frame in a place of 61 bytes, so all packets are alike
                        filled += FRAME;
                        if (filled == chunk.length) {
                            out.accept(chunk);
                            chunk = new byte[Packet.CHUNK];
                            filled = 0;
                        }
                    }
                    codec.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) deadline = 0;
                }
            }
            if (filled > 0) out.accept(chunk); // the rest stays zero, which the player skips
        } finally {
            codec.release();
        }
    }

    /** The size of a frame that begins like this, or a huge one if none does. */
    private static int size(byte head) {
        int kind = head >> 3 & 15;
        return (head & 0x83) == 0 && kind < SIZES.length ? SIZES[kind] : Integer.MAX_VALUE;
    }

    /** Add the hiss once, at the first decoded sound. Empty turns stay silent. */
    static Pcm withOpening(Pcm speaker) {
        return new Pcm() {
            boolean first = true;

            @Override
            public int move(byte[] raw, int n) throws IOException {
                if (first && n > 0) {
                    first = false;
                    speaker.move(Squelch.HEAR, Squelch.HEAR.length);
                }
                return speaker.move(raw, n);
            }
        };
    }

    /** Plays one message, then a soft two-note "over". Waits whenever pause says so. */
    static void play(Ear ear, boolean incoming, BooleanSupplier pause, BooleanSupplier stop) throws IOException, InterruptedException {
        try (Speaker speaker = new Speaker()) {
            decode(ear, pause, stop, incoming ? withOpening(speaker) : speaker);
            if (speaker.written == 0 || stop.getAsBoolean() || pause.getAsBoolean()) return;
            level = 0;
            byte[] over = over();
            speaker.move(over, over.length);
        } finally {
            level = 0;
        }
    }

    /** Only the two notes. */
    static void notes() throws IOException, InterruptedException {
        byte[] over = over();
        try (Speaker speaker = new Speaker()) {
            speaker.move(over, over.length);
        }
    }

    private static final class Speaker implements Pcm, AutoCloseable {
        final AudioTrack track;
        private final int size;
        int written, heard = -1;

        Speaker() throws IOException {
            int out = AudioFormat.CHANNEL_OUT_MONO, pcm16 = AudioFormat.ENCODING_PCM_16BIT;
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(pcm16).setChannelMask(out).build())
                    .setBufferSizeInBytes(size = Math.max(PCM * 10, 2 * AudioTrack.getMinBufferSize(RATE, out, pcm16))).build();
            if (track.getState() != AudioTrack.STATE_INITIALIZED) throw new IOException("no loudspeaker");
            track.play();
        }

        @Override
        public int move(byte[] raw, int n) throws IOException {
            int done = track.write(raw, 0, n);
            if (done < 0) throw new IOException("loudspeaker " + done);
            written += done / 2;
            return done;
        }

        /** Waits until the last of it has been heard. */
        int finish() throws InterruptedException {
            if (heard >= 0) return heard;
            byte[] silence = new byte[size]; // pushes the last words out, and starts the player if they were very few
            track.write(silence, 0, size);
            for (int k = 0; k < 100 && (heard = track.getPlaybackHeadPosition()) < written; k++) Thread.sleep(20);
            return heard;
        }

        @Override
        public void close() throws InterruptedException {
            try {
                finish();
                Thread.sleep(80); // what is still inside the phone
            } finally {
                track.release();
            }
        }
    }

    static void decode(Ear ear, BooleanSupplier pause, BooleanSupplier stop, Pcm out) throws IOException, InterruptedException {
        MediaCodec codec = codec(false);
        try {
            codec.configure(format(), null, null, 0);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long time = 0;
            for (byte[] chunk; (chunk = ear.take()) != null; ) {
                while (pause.getAsBoolean()) Thread.sleep(50);
                if (stop.getAsBoolean()) break;
                for (int f = 0; f < Packet.CHUNK; f += FRAME) {
                    int size = size(chunk[f]);
                    if (size > FRAME || (chunk[f] & 4) == 0) continue; // the empty rest of the last packet
                    int i;
                    while ((i = codec.dequeueInputBuffer(20_000)) < 0) drain(codec, info, out, 0);
                    codec.getInputBuffer(i).put(chunk, f, size);
                    codec.queueInputBuffer(i, 0, size, time, 0);
                    time += 20_000;
                    drain(codec, info, out, 0);
                }
            }
            int i = codec.dequeueInputBuffer(200_000);
            if (i >= 0) codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            for (int k = 0; k < 50 && !drain(codec, info, out, 20_000); k++) ;
        } finally {
            codec.release();
        }
    }

    /** Sound as nearly every device and browser plays it, in some 4 kB a second. */
    static void aac(byte[] raw, java.io.File file) throws IOException {
        android.media.MediaMuxer out = new android.media.MediaMuxer(file.getPath(), android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        try {
            MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1);
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 32_000);
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int at = 0, track = -1;
            boolean fed = false;
            for (long quiet = System.nanoTime(); (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) == 0; ) {
                if (System.nanoTime() - quiet > 5_000_000_000L) throw new IOException("the encoder says nothing");
                int i = fed ? -1 : codec.dequeueInputBuffer(5_000);
                if (i >= 0) {
                    ByteBuffer b = codec.getInputBuffer(i);
                    int n = Math.min(b.remaining(), raw.length - at) & ~1;
                    b.put(raw, at, n);
                    fed = n == 0;
                    codec.queueInputBuffer(i, 0, n, at / 2 * 1_000_000L / RATE, fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    at += n;
                }
                int o = codec.dequeueOutputBuffer(info, 5_000);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = out.addTrack(codec.getOutputFormat());
                    out.start();
                }
                if (o < 0) {
                    info.flags = 0;
                    continue;
                }
                quiet = System.nanoTime();
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) out.writeSampleData(track, codec.getOutputBuffer(o), info);
                codec.releaseOutputBuffer(o, false);
            }
            out.stop();
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new IOException(e);
        } finally {
            codec.release();
            out.release();
        }
    }

    /** Moves decoded sound on. True once the last of it has gone. */
    private static boolean drain(MediaCodec codec, MediaCodec.BufferInfo info, Pcm out, long wait) throws IOException {
        for (int o; (o = codec.dequeueOutputBuffer(info, wait)) != MediaCodec.INFO_TRY_AGAIN_LATER; ) {
            if (o < 0) continue; // news about the format, not sound
            byte[] raw = new byte[info.size];
            ByteBuffer b = codec.getOutputBuffer(o);
            ((Buffer) b).position(info.offset);
            b.get(raw);
            codec.releaseOutputBuffer(o, false);
            if (raw.length > 0) measure(raw, raw.length);
            out.move(raw, raw.length);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
        }
        return false;
    }

    /**
     * Plays two notes, records three seconds and plays them twice: as they were, and as the family would hear them.
     * Says in one line what happened at each step, so that a silent phone can be understood from afar.
     */
    static String check(Runnable speakNow) {
        StringBuilder s = new StringBuilder();
        try {
            byte[] over = over();
            Speaker a = new Speaker();
            a.move(over, over.length);
            s.append("notes ").append(a.finish()).append('/').append(a.written);
            a.close();
            speakNow.run();
            ByteBuffer raw = ByteBuffer.allocate(150 * PCM);
            Mic mic = new Mic();
            byte[] b = new byte[PCM];
            for (int n; raw.hasRemaining() && (n = mic.move(b, PCM)) > 0; ) {
                measure(b, n);
                raw.put(b, 0, Math.min(n, raw.remaining()));
            }
            s.append(" · mic ").append(mic.way).append(" x").append(Math.round(mic.gain * 10) / 10f).append(' ').append(raw.position() / PCM).append(" frames ").append(peak(raw.array(), raw.position()));
            mic.close();
            level = 0;
            Speaker c = new Speaker();
            c.move(raw.array(), raw.position());
            s.append(" · plain ").append(c.finish()).append('/').append(c.written);
            c.close();
            int length = raw.position();
            ((Buffer) raw).flip();
            Ear ear = new Ear(null);
            int[] n = {0};
            StringBuilder kinds = new StringBuilder();
            encode((x, k) -> {
                k = Math.min(k, raw.remaining());
                raw.get(x, 0, k);
                return k;
            }, () -> true, x -> {
                if (n[0]++ == 1) kinds.append(x[0] >> 3 & 15);
                ear.offer(n[0] - 1, x);
            });
            ear.over(n[0]);
            java.io.ByteArrayOutputStream heard = new java.io.ByteArrayOutputStream();
            Speaker d = new Speaker();
            decode(ear, () -> false, () -> false, (x, k) -> {
                heard.write(x, 0, k);
                return d.move(x, k);
            });
            s.append(" · coded ").append(n[0]).append(" kind ").append(kinds).append(" of ").append(length / PCM).append(" · decoded ").append(heard.size() / PCM).append(' ')
                    .append(peak(heard.toByteArray(), heard.size())).append(' ').append(d.finish()).append('/').append(d.written);
            d.close();
        } catch (IOException | RuntimeException | InterruptedException e) {
            s.append(" · ").append(e);
        }
        level = 0;
        return s.toString();
    }

    private static String peak(byte[] raw, int n) {
        int top = 0;
        for (int i = 0; i + 1 < n; i += 2) top = Math.max(top, Math.abs((short) (raw[i] & 255 | raw[i + 1] << 8)));
        return top * 100 / 32_768 + "%";
    }

    private static void measure(byte[] raw, int n) {
        double sum = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            double s = (short) (raw[i] & 255 | raw[i + 1] << 8) / 32768.0;
            sum += s * s;
        }
        float now = (float) Math.min(1, 5 * Math.sqrt(sum / (n / 2 + 1)));
        level = Math.max(now, level * .8f);
    }

    private static byte[] over() {
        int half = RATE / 11;
        ByteBuffer b = ByteBuffer.allocate(half * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < half * 2; i++) {
            double fade = Math.sin(Math.PI * (i % half) / half);
            b.putShort((short) (3500 * fade * Math.sin(2 * Math.PI * (i < half ? 587 : 880) * i / RATE)));
        }
        return b.array();
    }
}
