package app.lumbre;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Local radio opening sounds, mono 16-bit PCM at the same rate as the voice. */
final class Squelch {
    static final byte[] TALK = burst(76, 17);
    static final byte[] HEAR = burst(118, 41);

    private static byte[] burst(int ms, int seed) {
        int count = Voice.RATE * ms / 1000;
        ByteBuffer pcm = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN);
        java.util.Random noise = new java.util.Random(seed);
        double low = 0, high = 0;
        for (int i = 0; i < count; i++) {
            // White noise through a narrow radio speaker, with a quick catch and a softer tail.
            double white = 2 * noise.nextDouble() - 1;
            low += .24 * (white - low);
            high += .80 * (white - high);
            double t = i / (double) (count - 1);
            double gate = Math.min(1, i / 32.0) * Math.min(1, (1 - t) * 4);
            double crackle = .65 + .35 * Math.cos(10 * Math.PI * t) * Math.exp(-4 * t);
            pcm.putShort((short) (12000 * (high - low) * gate * crackle * (1 - .75 * t)));
        }
        return pcm.array();
    }

    /** Called only on a microphone worker. Bound the wait even if Android won't start the track. */
    static boolean talk(int volume, AudioDeviceInfo headset) {
        if (volume <= 0) return false;
        try {
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(headset == null
                            ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(Voice.RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(TALK.length).build();
            try {
                if (headset != null && !track.setPreferredDevice(headset)) return false;
                if (track.write(TALK, 0, TALK.length) != TALK.length) return false;
                track.setVolume(volume / (float) Loud.MOST);
                track.play();
                long end = SystemClock.elapsedRealtime() + 250;
                while (track.getPlaybackHeadPosition() < TALK.length / 2) {
                    if (SystemClock.elapsedRealtime() >= end) return false;
                    SystemClock.sleep(4);
                }
                return true;
            } finally {
                track.release();
            }
        } catch (RuntimeException e) {
            android.util.Log.w("lumbre", "walkie sound", e);
            return false;
        }
    }
}
