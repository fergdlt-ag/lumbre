package app.lumbre;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaCodec;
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
    private static final int RATE = 16000, FRAME = 61, PCM = 640; // 20 ms: 61 bytes coded, 640 raw

    /** How loud the voice is right now, 0 to 1. The fire and the animals follow it. */
    static volatile float level;

    private static MediaFormat format() {
        MediaFormat f = MediaFormat.createAudioFormat(CODEC, RATE, 1);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 23850);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM);
        return f;
    }

    /** Records while the button is held, handing over a tenth of a second at a time. */
    static void record(BooleanSupplier held, Consumer<byte[]> out) throws IOException {
        int in = AudioFormat.CHANNEL_IN_MONO, pcm16 = AudioFormat.ENCODING_PCM_16BIT;
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, in, pcm16,
                Math.max(PCM * 10, 2 * AudioRecord.getMinBufferSize(RATE, in, pcm16)));
        MediaCodec codec = MediaCodec.createEncoderByType(CODEC);
        try {
            codec.configure(format(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            mic.startRecording();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] raw = new byte[PCM], chunk = new byte[Packet.CHUNK];
            int filled = 0;
            long time = 0, deadline = Long.MAX_VALUE;
            while (System.nanoTime() < deadline) {
                int i = deadline == Long.MAX_VALUE ? codec.dequeueInputBuffer(20_000) : -1;
                if (i >= 0) {
                    int n = held.getAsBoolean() ? mic.read(raw, 0, PCM) : 0;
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
                for (int o; (o = codec.dequeueOutputBuffer(info, 5_000)) >= 0; ) {
                    ByteBuffer b = codec.getOutputBuffer(o);
                    ((Buffer) b).position(info.offset); // the cast keeps Android 8 happy
                    for (int left = info.size, n; left > 0; left -= n) {
                        n = Math.min(left, chunk.length - filled);
                        b.get(chunk, filled, n);
                        filled += n;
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
            level = 0;
            codec.release();
            mic.release();
        }
    }

    /** Plays one message, then a soft two-note "over". Waits whenever pause says so. */
    static void play(Ear ear, BooleanSupplier pause, BooleanSupplier stop) throws IOException, InterruptedException {
        int out = AudioFormat.CHANNEL_OUT_MONO, pcm16 = AudioFormat.ENCODING_PCM_16BIT;
        int size = Math.max(PCM * 10, 2 * AudioTrack.getMinBufferSize(RATE, out, pcm16));
        AudioTrack speaker = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(pcm16).setChannelMask(out).build())
                .setBufferSizeInBytes(size).build();
        MediaCodec codec = MediaCodec.createDecoderByType(CODEC);
        try {
            codec.configure(format(), null, null, 0);
            codec.start();
            speaker.play();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long time = 0;
            for (byte[] chunk; (chunk = ear.take()) != null; ) {
                while (pause.getAsBoolean()) Thread.sleep(50);
                if (stop.getAsBoolean()) break;
                for (int f = 0; f < Packet.CHUNK; f += FRAME) {
                    if ((chunk[f] >> 3 & 15) != 8) continue; // not a 23.85 kbit/s speech frame
                    int i = codec.dequeueInputBuffer(200_000);
                    if (i < 0) continue;
                    codec.getInputBuffer(i).put(chunk, f, FRAME);
                    codec.queueInputBuffer(i, 0, FRAME, time, 0);
                    time += 20_000;
                    drain(codec, info, speaker, 0);
                }
            }
            int i = codec.dequeueInputBuffer(200_000);
            if (i >= 0) codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            for (int k = 0; k < 20 && !drain(codec, info, speaker, 20_000); k++) ;
            level = 0;
            byte[] over = over();
            speaker.write(over, 0, over.length);
            speaker.stop(); // lets what is already queued finish
            Thread.sleep(1000L * size / (RATE * 2) + 100);
        } finally {
            level = 0;
            codec.release();
            speaker.release();
        }
    }

    /** Moves decoded sound to the loudspeaker. True once the last of it has gone. */
    private static boolean drain(MediaCodec codec, MediaCodec.BufferInfo info, AudioTrack speaker, long wait) {
        for (int o; (o = codec.dequeueOutputBuffer(info, wait)) >= 0; ) {
            byte[] raw = new byte[info.size];
            ByteBuffer b = codec.getOutputBuffer(o);
            ((Buffer) b).position(info.offset);
            b.get(raw);
            codec.releaseOutputBuffer(o, false);
            if (raw.length > 0) measure(raw, raw.length);
            speaker.write(raw, 0, raw.length);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
        }
        return false;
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
