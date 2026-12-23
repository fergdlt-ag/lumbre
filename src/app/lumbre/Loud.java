package app.lumbre;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;

/**
 * How loud Lumbre is, whatever the volume of the phone. Android has one volume for everything that plays, so while a voice
 * sounds we ask the music to wait, put our own volume, and leave everything as it was.
 * Loudspeaker and headphones each have their own: what is right on the table would hurt in the ear.
 */
final class Loud {
    static final int MOST = 10;
    private static final int MUSIC = AudioManager.STREAM_MUSIC;
    private static int users;
    private static AudioFocusRequest quiet;

    private static AudioManager audio(Context c) {
        return c.getSystemService(AudioManager.class);
    }

    /** Is the sound going to somebody's ears, or to a car? */
    static boolean outside(Context c) {
        for (AudioDeviceInfo d : audio(c).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) switch (d.getType()) {
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case 22: // USB headset
            case 23: // hearing aid
            case 26: // Bluetooth LE headset
                return true;
            default:
        }
        return false;
    }

    static int get(Context c) {
        boolean ears = outside(c);
        return Vault.prefs(c).getInt(ears ? "loud.ears" : "loud", ears ? 4 : 8);
    }

    static synchronized void set(Context c, int volume) {
        Vault.prefs(c).edit().putInt(outside(c) ? "loud.ears" : "loud", Math.max(0, Math.min(MOST, volume))).apply();
        if (users > 0) apply(c);
    }

    /** Before something sounds. Every "begin" needs its "end". */
    static synchronized void begin(Context c) {
        if (users++ > 0) return;
        restore(c); // in case we were cut off last time
        quiet = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();
        audio(c).requestAudioFocus(quiet);
        Vault.prefs(c).edit().putInt("loud.before", audio(c).getStreamVolume(MUSIC)).putBoolean("loud.where", outside(c)).commit();
        apply(c);
    }

    static synchronized void end(Context c) {
        if (users == 0 || --users > 0) return;
        restore(c);
        audio(c).abandonAudioFocusRequest(quiet);
    }

    private static void apply(Context c) {
        int most = audio(c).getStreamMaxVolume(MUSIC), v = get(c);
        int ours = v == 0 ? 0 : Math.max(1, Math.round(v * most / (float) MOST));
        Vault.prefs(c).edit().putInt("loud.ours", ours).commit();
        put(c, ours);
    }

    /** Gives the phone its volume back, unless somebody has changed it meanwhile, or the headphones have gone. */
    static synchronized void restore(Context c) {
        SharedPreferences p = Vault.prefs(c);
        int before = p.getInt("loud.before", -1);
        if (before < 0) return;
        if (audio(c).getStreamVolume(MUSIC) == p.getInt("loud.ours", -1) && p.getBoolean("loud.where", false) == outside(c)) put(c, before);
        p.edit().remove("loud.before").commit();
    }

    private static void put(Context c, int volume) {
        try {
            audio(c).setStreamVolume(MUSIC, volume, 0);
        } catch (SecurityException e) {
            android.util.Log.w("lumbre", "volume", e); // "do not disturb" does not let us
        }
    }
}
