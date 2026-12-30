package app.lumbre;

import android.app.NotificationManager;
import android.content.Intent;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;

/** Android 12+. One explicit grant, one outing, one Bluetooth communication device.
 * Media keys are requests, never proof that the wearer pressed a particular earbud. */
final class Headset extends AudioDeviceCallback {
    final Item trip;
    private final long due;
    private final Radio radio;
    private final Hearth hearth;
    private final AudioManager audio;
    private final AudioDeviceInfo device;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Integer> group = new TreeSet<>();
    private final MediaSession session;
    private final Buttons buttons = new Buttons();
    private final Runnable expire = this::close;
    private volatile boolean sending;
    private long deadline;
    private final long armedAt = SystemClock.uptimeMillis();
    private boolean routing;
    private final Runnable timeout = () -> finish();

    static AudioDeviceInfo find(AudioManager audio) {
        AudioDeviceInfo only = null;
        for (AudioDeviceInfo d : audio.getAvailableCommunicationDevices()) {
            if (!wireless(d)) continue;
            if (only != null) return null; // never guess which one the wearer meant
            only = d;
        }
        return only;
    }

    private static boolean wireless(AudioDeviceInfo d) {
        return d != null && (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET);
    }

    Headset(Radio r, Item i, AudioDeviceInfo d) {
        radio = r;
        trip = i;
        hearth = r.hearth;
        due = hearth.outings.walk(i).due;
        for (int id : i.list) if (id != hearth.me) group.add(id);
        device = d;
        audio = r.getSystemService(AudioManager.class);
        session = new MediaSession(r, "Lumbre outing");
    }

    // Also called under the hearth lock immediately before creating a voice.
    boolean current() {
        synchronized (hearth) {
            if (radio.headset != this || radio.hearth != hearth || hearth.outings.outing() != trip
                    || group.isEmpty() || radio.now() >= due) return false;
            for (int id : group) {
                Tribe.Person p = hearth.tribe.get(id);
                if (p == null || p.gone) return false;
            }
            return !trip.family || hearth.tribe.people().size() == group.size() + 1;
        }
    }

    private boolean connected() {
        AudioDeviceInfo d = find(audio);
        NotificationManager nm = radio.getSystemService(NotificationManager.class);
        return d != null && d.getId() == device.getId() && nm.areNotificationsEnabled()
                && nm.getNotificationChannel("still").getImportance() != NotificationManager.IMPORTANCE_NONE
                && radio.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    void start() {
        if (!current() || !connected()) { close(); return; }
        audio.registerAudioDeviceCallback(this, main);
        session.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 0, 0)
                .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP).build());
        session.setCallback(new MediaSession.Callback() {
            @Override public boolean onMediaButtonEvent(Intent intent) {
                if (radio.headset != Headset.this || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return false;
                KeyEvent e = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (e == null || e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() != 0 || e.isCanceled() || e.getEventTime() < armedAt) return true;
                int uid = session.getCurrentControllerInfo().getUid();
                int action = buttons.command(uid, e.getKeyCode(), e.getEventTime(), SystemClock.uptimeMillis(), sending);
                if (action == Buttons.END) finish();
                if (action == Buttons.CONFIRM) beep(ToneGenerator.TONE_PROP_BEEP);
                if (action == Buttons.BEGIN) begin();
                return true;
            }
            @Override public void onStop() { close(); }
            @Override public void onPause() { finish(); }
        }, main);
        session.setActive(true);
        main.postDelayed(expire, Math.max(1, due - radio.now()));
        beep(ToneGenerator.TONE_PROP_ACK);
    }

    static final class Buttons {
        static final int BEGIN = 1, END = 2, CONFIRM = 3;
        private long last = -10000, confirm = -10000;

        int command(int uid, int key, long when, long now, boolean live) {
            // Android system and the Bluetooth stack. Ignore other media controllers.
            if ((uid != 1000 && uid != 1002) || when > now || now - when > 1500 || when - last < 300) return 0;
            boolean toggle = key == KeyEvent.KEYCODE_HEADSETHOOK || key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            boolean play = key == KeyEvent.KEYCODE_MEDIA_PLAY;
            if (!toggle && !play && key != KeyEvent.KEYCODE_MEDIA_PAUSE && key != KeyEvent.KEYCODE_MEDIA_STOP) return 0;
            last = when;
            boolean again = when - confirm <= 3000;
            confirm = -10000;
            if (live) return END;
            if (toggle) return BEGIN;
            if (!play) return 0;
            // Some devices send PLAY automatically when put on. Require confirmation.
            if (again) return BEGIN;
            confirm = when;
            return CONFIRM;
        }
    }

    @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
        if (radio.headset == this && !connected()) close();
    }

    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] gone) {
        for (AudioDeviceInfo d : gone) if (d.getId() == device.getId()) close();
    }

    void check() {
        if (!current()) close();
    }

    private void begin() {
        if (!current() || !connected()) { close(); return; }
        if (routing || radio.recording || audio.getMode() != AudioManager.MODE_NORMAL || audio.isMicrophoneMute()) return;
        try {
            routing = true;
            audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
            if (!audio.setCommunicationDevice(device)) { close(); return; }
            deadline = SystemClock.elapsedRealtime() + 15000;
            sending = true;
            radio.recording = true;
            radio.headsetChanged();
            if (!sending) { radio.recording = false; return; }
            main.postDelayed(timeout, 15000);
            new Thread(this::transmit, "headset").start();
        } catch (RuntimeException e) { close(); }
    }

    private boolean routed() {
        AudioDeviceInfo d = audio.getCommunicationDevice();
        return d != null && d.getId() == device.getId() && audio.getMode() == AudioManager.MODE_IN_COMMUNICATION;
    }

    private void transmit() {
        boolean failed = false;
        try {
            long until = SystemClock.elapsedRealtime() + 3000;
            while (sending && !routed() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(40);
            if (!sending) return;
            if (!routed()) throw new IOException("Bluetooth unavailable");
            int in = AudioFormat.CHANNEL_IN_MONO, pcm = AudioFormat.ENCODING_PCM_16BIT;
            AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, Voice.RATE,
                    in, pcm, Math.max(6400, 2 * AudioRecord.getMinBufferSize(Voice.RATE, in, pcm)));
            try {
                if (!sending) return;
                mic.startRecording();
                byte[] discard = new byte[640];
                if (mic.read(discard, 0, discard.length) <= 0 || !wireless(mic.getRoutedDevice()) || !routed())
                    throw new IOException("No headset microphone");
                int source = mic.getRoutedDevice().getId();
                if (!live() || !current()) return;
                speak(mic, source);
            } finally { mic.release(); }
        } catch (IOException | RuntimeException e) {
            failed = true;
            android.util.Log.w("lumbre", "headset", e);
        } finally {
            boolean error = failed;
            main.post(() -> {
                finish();
                radio.recording = false;
                if (error) close();
                else if (radio.headset == this) beep(ToneGenerator.TONE_PROP_NACK);
                radio.headsetChanged();
            });
        }
    }

    private void speak(AudioRecord mic, int source) throws IOException {
        Item voice;
        synchronized (hearth) {
            if (!live() || !current()) return;
            voice = hearth.speak(trip.family ? java.util.Collections.emptySet() : group);
        }
        if (voice == null) return;
        main.post(() -> {
            if (sending && current()) {
                radio.listen(true);
                beep(ToneGenerator.TONE_PROP_ACK);
            }
        });
        byte[] stream = Keys.random(16);
        int[] pieces = {0};
        try {
            Voice.encode((raw, size) -> read(mic, source, raw, size), this::live,
                    chunk -> hearth.piece(voice, pieces[0]++, chunk, stream));
        } finally {
            Voice.level = 0;
            hearth.over(voice, pieces[0], stream);
        }
    }

    boolean live() { return sending && SystemClock.elapsedRealtime() < deadline && radio.now() < due; }

    private int read(AudioRecord mic, int source, byte[] raw, int size) throws IOException {
        int n = mic.read(raw, 0, size);
        if (!live()) return 0;
        AudioDeviceInfo d = mic.getRoutedDevice();
        if (n <= 0 || d == null || d.getId() != source || !routed()) throw new IOException("Headset route lost");
        return n;
    }

    private void beep(int sound) {
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 65);
            tone.startTone(sound, 180);
            main.postDelayed(tone::release, 300);
        } catch (RuntimeException ignored) { }
    }

    void finish() {
        sending = false;
        main.removeCallbacks(timeout);
        if (routing) {
            routing = false;
            try {
                audio.clearCommunicationDevice();
                audio.setMode(AudioManager.MODE_NORMAL);
            } catch (RuntimeException e) {
                android.util.Log.w("lumbre", "audio route", e);
            }
        }
    }

    void close() {
        if (radio.headset != this) return;
        radio.headset = null;
        finish();
        main.removeCallbacks(expire);
        audio.unregisterAudioDeviceCallback(this);
        session.release();
        radio.headsetChanged();
    }
}
