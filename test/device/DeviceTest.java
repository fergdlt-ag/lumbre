package app.lumbre;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.NotificationManager;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.service.notification.StatusBarNotification;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * One functional test for each thing Lumbre does, on a real Android. The screen is used as a person would, through what
 * it says; the rest of the family are Pals. Nothing but Android itself is needed. test/FEATURES.md lists them all.
 */
public final class DeviceTest extends Instrumentation {
    interface Job {
        void run() throws Exception;
    }

    private static final String AT = "127.0.0.1:1883";
    private Context app;
    private UiAutomation ui;
    private Activity screen;
    private Broker broker;
    private Pal luna, ben;
    private String phase, seen = ""; // what the camera showed, to understand a failure
    private boolean real;            // look also at the real map servers: REAL=yes test/device/run.sh trails
    private int failed;
    private List<byte[]> speech;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        phase = b.getString("phase", "light");
        real = "yes".equals(b.getString("real"));
        start();
    }

    @Override
    public void onStart() {
        super.onStart();
        try {
            app = getTargetContext();
            ui = getUiAutomation();
            android.accessibilityservice.AccessibilityServiceInfo all = ui.getServiceInfo();
            all.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            ui.setServiceInfo(all);
            broker = new Broker();
            if (Arrays.asList("light", "calls", "audio", "trails", "day", "roads").contains(phase)) light();
            else if (phase.equals("seed")) seed();
            else if (phase.equals("off")) off();
            else if (phase.equals("again")) again();
            else if (phase.equals("allow")) allow();
            else if (phase.equals("install")) install();
            else if (phase.equals("installed")) installed();
            else if (phase.equals("scan")) scan();
            else if (phase.equals("join")) join();
            else throw new IllegalArgumentException("no such part: " + phase);
        } catch (Throwable e) {
            failed++;
            say("FAILED setup " + e);
            say("    on the screen: " + words(root(), new StringBuilder()));
        }
        finish(failed == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, new Bundle());
    }

    // ---------------------------------------------------------------- the family starts here

    /** Ana starts a family, and Luna and Ben come in. */
    private void begin() throws Exception {
        test("start-family", () -> {
            open();
            Tiles.Web real = Tiles.web;
            try {
                Tiles.web = url -> { throw new java.io.IOException("offline"); };
                click(R.string.personal_map);
                sees(R.string.personal_hint);
                check(find(app.getString(R.string.set_off)) == null, "no sharing before joining");
                View map = viewOf(R.string.pick_place);
                tapOn(map);
                click(R.string.garmin);
                sees(R.string.point_maps_help);
                click(app.getString(android.R.string.cancel));
                click(R.string.navigate_back);
                sees(R.string.light);
                check(!Vault.any(app), "using the map did not create a family");
            } finally {
                Tiles.web = real;
            }
            click(R.string.light);
            sees(R.string.pick);
            runOnMainSync(() -> {
                ViewGroup grid = ((MainActivity) screen).joins.animals(); // leave the live screen at its actual size
                float density = app.getResources().getDisplayMetrics().density;
                for (int width : new int[]{288, 328, 356}) {
                    int pixels = Math.round(width * density);
                    grid.measure(View.MeasureSpec.makeMeasureSpec(pixels, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    grid.layout(0, 0, pixels, grid.getMeasuredHeight());
                    for (int i = 0; i < grid.getChildCount(); i++) {
                        View animal = grid.getChildAt(i);
                        check(animal.getLeft() >= 0 && animal.getRight() <= pixels
                                && animal.getWidth() >= Math.round(48 * density), "every animal fits at " + width);
                    }
                }
            });
            type(R.string.your_name, "Ana");
            click("Owl");
            click(R.string.own_relay);
            type("host:port", AT);
            click(android.R.string.ok);
            click(R.string.enter);
            until("the fire is lit", () -> radio() != null && radio().hearth.admin() && radio().linked);
            sees(R.string.alone);
            check(radio().hearth.name.equals("Ana") && radio().hearth.animal == 3, "name and animal");
        });
        test("alone-first", () -> {
            open();
            sees(R.string.alone);
            click(R.string.more);
            click(R.string.personal_map);
            sees(R.string.personal_hint);
            click(R.string.navigate_back);
            sees(R.string.invite);
        });
        test("invite-qr", () -> {
            luna = new Pal(dir("luna"), "Luna", AT, invitation(null));
            sees(app.getString(R.string.knock, "Luna"));
            sees(app.getString(R.string.knock_far, "Luna"));
            until("Bluetooth is offered", () -> words(root(), new StringBuilder()).toLowerCase().contains(app.getString(R.string.use_blue).toLowerCase()));
            check(luna.h.me == 0 && find(app.getString(R.string.let_in)) == null, "nobody comes in with the QR alone, nor from far away");
            luna.nearby();
            click(R.string.let_in);
            until("Luna is in", () -> luna.h.me != 0 && radio().hearth.others().size() == 1);
            until("the screen goes back to the fire", () -> find(app.getString(R.string.invite_title)) == null);
            ben = new Pal(dir("ben"), "Ben", AT, invitation(null));
            ben.nearby();
            sees(app.getString(R.string.knock, "Ben"));
            click(R.string.let_in);
            until("Ben is in, and knows Luna", () -> ben.h.others().size() == 2 && luna.h.others().size() == 2 && ben.h.peers.ready(luna.h.peers.me));
            ben.leaves();
            luna.leaves();
            apart();
        });
    }

    /** Only what the tests about updates and restarts need to find. */
    private void seed() throws Exception {
        begin();
        for (String words : new String[]{"hola familia", "sin Ben"}) radio().hearth.write(words, Hearth.nobody());
        radio().hearth.write("solo para ti", Collections.singleton(luna.h.me));
        radio().hearth.expel(ben.h.me);
        until("Luna has it all", 60, () -> luna.texts().containsAll(Arrays.asList("hola familia", "sin Ben", "solo para ti")) && radio().hearth.others().size() == 1);
        Thread.sleep(3000); // written down
    }

    /** In parts, so that several phones can do it at the same time. Each begins with a family of its own. */
    private void light() throws Exception {
        begin();
        boolean all = phase.equals("light");
        if (all || phase.equals("calls")) calls();
        if (all || phase.equals("audio")) audio();
        if (all || phase.equals("trails")) trails();
        if (all || phase.equals("day")) day();
        if (all || phase.equals("roads")) roads();
    }

    /** One person talks with another as on a telephone. It needs a family and nothing else. */
    private void calls() throws Exception {
        test("calls", () -> {
            home();
            Pal.Calling l = luna.calls = luna.new Calling(words());
            Phone phone = radio().getPhone();
            List<Integer> loudOnly = Collections.singletonList(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
            java.util.function.Supplier<List<Integer>> all = () -> Arrays.asList(android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
            int[] taken = {0};
            java.util.function.Predicate<Integer> well = kind -> { taken[0] = kind; return true; };
            java.util.function.Supplier<List<Integer>> real = phone.there;
            java.util.function.Predicate<Integer> asks = phone.take;
            try {
                phone.there = all; // the emulated one has no ear: it has to believe that it does
                phone.take = well;
                l.call(radio().hearth.peers.me);
                Thread.sleep(4000);
                check(phone.getCalls().getNow() == null && notified(14).isEmpty(), "whoever has not switched them on is not called");
                l.end();
                click(R.string.more);
                click(R.string.calls);
                click(R.string.calls_straight);
                click(android.R.string.ok);
                check(Phone.Companion.mode(app) == Phone.STRAIGHT, "only straight");
                click(R.string.more);
                click(R.string.calls);
                click(R.string.calls_relay);
                click(android.R.string.ok);
                pick(luna);
                click(R.string.messages);

                click(R.string.call); // we call
                until("it rings at Luna's", 30, () -> l.is(Call.State.RINGING));
                sees(R.string.call_rings);
                check(recordings() == 0, "no microphone before she answers");
                l.answer();
                until("both talk", 30, () -> l.is(Call.State.TALKING) && phone.getCalls().getNow().getState() == Call.State.TALKING);
                until("the microphone is open", () -> recordings() == 1);
                until("the sound goes straight", 30, () -> phone.straight());
                sees(R.string.call_straight);
                int before = l.heard;
                Thread.sleep(4000);
                int got = l.heard - before, waits = phone.waiting();
                say("   in four seconds Luna hears " + got + " of 200 frames; " + waits + " frames wait here");
                check(got > 150 && waits < 40, "Luna hears us, and what she says does not pile up");
                shot("call");
                radio().talk(true, Collections.emptySet());
                check(!radio().recording, "the walkie keeps quiet meanwhile");
                click(R.string.call_mute);
                until("the microphone is closed", () -> recordings() == 0);
                before = l.heard;
                Thread.sleep(2000);
                check(l.heard - before > 70, "and from outside nobody sees it");
                click(R.string.call_unmute);
                until("open again", () -> recordings() == 1);
                phone.lost(Collections.singletonList(android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET)); // somebody pulls the headphones out
                sees(R.string.call_waits);
                until("nothing goes in or out", () -> recordings() == 0);
                if (Build.VERSION.SDK_INT >= 31) {
                    for (boolean breaks : new boolean[]{false, true}) {
                        phone.take = to -> { if (breaks) throw new IllegalStateException("no such device"); return false; };
                        click(R.string.call_resume);
                        Thread.sleep(1500);
                        check(recordings() == 0 && phone.getCalls().getNow().getHeld(), "not while the sound would come out somewhere else");
                    }
                    phone.take = well;
                    click(R.string.call_resume);
                    until("until the person goes on", () -> recordings() == 1);
                    if (!phone.getLoud()) click(R.string.call_loud);
                    until("on the loudspeaker", () -> phone.getLoud() && taken[0] == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
                    click(R.string.call_mute);
                    phone.take = to -> false; // Android does not give the sound back to the ear
                    click(R.string.call_ear);
                    sees(R.string.call_waits);
                    check(recordings() == 0 && phone.silent(), "then nothing more comes out of the loudspeaker");
                    click(R.string.call_resume);
                    Thread.sleep(1000);
                    check(phone.silent() && phone.getCalls().getNow().getHeld(), "nor after trying again, as long as it does not");
                    phone.take = well;
                    click(R.string.call_resume);
                    until("until it does", () -> !phone.silent());
                    check(recordings() == 0 && phone.getCalls().getNow().getMuted(), "and a closed microphone stays closed");
                    click(R.string.call_unmute);

                    // A tablet, which has only the loudspeaker. Somebody used headphones, and pulls them out
                    phone.there = () -> loudOnly;
                    phone.lost(Collections.singletonList(android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET));
                    sees(R.string.call_no_ear);
                    click(R.string.call_resume);
                    Thread.sleep(1000);
                    check(phone.silent() && recordings() == 0 && !phone.getLoud(), "what was for the ears does not come out of the loudspeaker");
                    phone.there = all; // and in again
                    click(R.string.call_resume);
                    until("it goes on where it was", () -> recordings() == 1 && !phone.getLoud() && taken[0] == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
                    phone.there = () -> loudOnly;
                    phone.lost(Collections.singletonList(android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET));
                    click(R.string.call_loud);
                    check(phone.silent(), "nor by choosing it, until they go on");
                    click(R.string.call_resume);
                    until("aloud, because they wanted it", () -> recordings() == 1 && phone.getLoud() && taken[0] == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
                    sees(R.string.call_aloud); // and not "back to the ear", which is not there
                    phone.there = all;
                    radio().changed();
                    click(R.string.call_ear);
                    until("back at the ear", () -> recordings() == 1 && !phone.getLoud() && taken[0] == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
                } else click(R.string.call_resume);
                until("until the person goes on", () -> recordings() == 1);
                android.media.AudioManager audio = app.getSystemService(android.media.AudioManager.class);
                android.media.AudioFocusRequest other = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).build();
                audio.requestAudioFocus(other); // as a normal phone call does
                sees(R.string.call_waits);
                until("it waits for that one too", () -> recordings() == 0);
                audio.abandonAudioFocusRequest(other);
                Thread.sleep(1500);
                check(recordings() == 0, "and does not go on by itself");
                click(R.string.call_resume);
                until("open once more", () -> recordings() == 1);
                l.far = true; // she goes out of the Wi-Fi
                until("then it goes through the relay", 30, () -> !phone.straight());
                sees(R.string.call_relay);
                Thread.sleep(2000);
                before = l.heard;
                Thread.sleep(4000);
                say("   through the relay " + (l.heard - before) + " of 200");
                check(l.heard - before > 140, "and she still hears us");
                click(R.string.call_end);
                until("both are free", () -> l.is(Call.State.ENDED) && recordings() == 0);
                click(R.string.call_close);
                sees(app.getString(R.string.write_to, "Luna"));

                away(); // she calls
                l.far = false;
                l.call(radio().hearth.peers.me);
                until("it rings here", 30, () -> notified(14).contains(app.getString(R.string.call_in, "Luna")));
                shot("call-rings");
                say("   melody " + shell("settings get system ringtone").trim() + ", volume " + app.getSystemService(android.media.AudioManager.class).getStreamVolume(android.media.AudioManager.STREAM_RING)
                        + ", mode " + app.getSystemService(android.media.AudioManager.class).getRingerMode());
                until("and it can be heard", 10, () -> rings());
                Thread.sleep(6000);
                check(rings(), "and goes on");
                android.app.PendingIntent tap = null;
                for (StatusBarNotification n : app.getSystemService(NotificationManager.class).getActiveNotifications()) if (n.getId() == 14) tap = n.getNotification().contentIntent;
                open();
                tap.send();
                check(recordings() == 0, "no microphone while it rings");
                phone.there = () -> loudOnly; // on a tablet
                click(R.string.call_answer);
                until("it stops at once", 5, () -> !rings());
                until("Luna hears that somebody is there", 30, () -> l.is(Call.State.TALKING));
                if (Build.VERSION.SDK_INT >= 31) {
                    sees(R.string.call_no_ear);
                    Thread.sleep(1000);
                    check(phone.silent() && recordings() == 0 && !phone.getLoud(), "nothing in the room before somebody chooses it");
                    phone.there = all; // headphones, just then
                    click(R.string.call_resume);
                }
                until("both talk again", 30, () -> !phone.getLoud() && recordings() == 1 && notified(14).isEmpty());
                l.end();
                until("she hangs up", () -> phone.getCalls().getNow().getState() == Call.State.ENDED && recordings() == 0);
                sees(R.string.call_over);
                click(R.string.call_close);

                l.call(radio().hearth.peers.me);
                click(R.string.call_decline);
                until("she is told", () -> l.is(Call.State.ENDED) && l.call().getWhy() == Call.Why.DECLINED);
                until("the screen goes by itself", 15, () -> find(app.getString(R.string.call_declined)) == null);
                away();
                l.call(radio().hearth.peers.me);
                until("it rings", 30, () -> notified(14).contains(app.getString(R.string.call_in, "Luna")));
                l.end();
                until("a call that nobody took leaves a note", () -> notified(14).contains(app.getString(R.string.call_missed)) && !notified(14).contains(app.getString(R.string.call_in, "Luna")));
                app.getSystemService(NotificationManager.class).cancelAll();

                android.app.NotificationChannel none = new android.app.NotificationChannel("calls-blocked", "test", NotificationManager.IMPORTANCE_NONE);
                NotificationManager nm = app.getSystemService(NotificationManager.class);
                nm.createNotificationChannel(none);
                String usual = radio().notices.ringsIn;
                try { // somebody does not want to see calls, and nothing else is switched off
                    radio().notices.ringsIn = "calls-blocked";
                    l.call(radio().hearth.peers.me);
                    until("Luna hears that it rings", 30, () -> l.is(Call.State.RINGING));
                    Thread.sleep(2000);
                    check(!rings() && notified(14).isEmpty(), "what is not seen is not heard");
                    l.end();
                } finally {
                    radio().notices.ringsIn = usual;
                    nm.deleteNotificationChannel("calls-blocked");
                }
                check(radio().notices.canRing() && radio().notices.wanted(null) == NotificationManager.IMPORTANCE_HIGH && radio().notices.wanted(none) == NotificationManager.IMPORTANCE_NONE, "and whoever had switched them off keeps them so");
                Ringer bell = new Ringer(app); // nobody tells it that the call is over
                runOnMainSync(() -> bell.start(3000));
                until("it rings", 3, () -> rings());
                Thread.sleep(1500);
                runOnMainSync(() -> bell.start(5000)); // and another one comes
                Thread.sleep(3000);
                check(rings() && awakeFor("lumbre:ring"), "the end of the first is not that of the second");
                until("it stops by itself", 5, () -> !rings() && !awakeFor("lumbre:ring"));
                home();
            } finally { // the next test finds the phone as it was, whatever happened
                runOnMainSync(phone::close);
                phone.there = real;
                phone.take = asks;
                l.close();
                luna.calls = null;
            }
        });
    }

    /** Something to say, coded as the microphone would: two seconds that go up and down. */
    private List<byte[]> words() throws Exception {
        List<byte[]> all = new java.util.ArrayList<>();
        int[] n = {0};
        Voice.encode((raw, size) -> {
            java.nio.ShortBuffer b = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            for (int i = 0; i < size / 2; i++, n[0]++) b.put((short) (6000 * Math.sin(n[0] * (.05 + .03 * Math.sin(n[0] / 4000.)))));
            return n[0] > 2 * Voice.RATE ? 0 : size;
        }, () -> true, all::add);
        check(all.size() >= 15, "two seconds of speech: " + all.size());
        return all;
    }

    /** The walkie: to talk, to listen, and how loud. */
    private void audio() throws Exception {
        test("talk", () -> {
            home();
            View mic = viewOf(R.string.hold);
            touch(mic, MotionEvent.ACTION_DOWN);
            long press = SystemClock.elapsedRealtime();
            until("it records while held", 5, () -> radio().recording);
            until("the first words arrive", 30, () -> luna.latest(Item.VOICE) != null && luna.heard.get(luna.latest(Item.VOICE).id) != null);
            long first = SystemClock.elapsedRealtime() - press;
            Thread.sleep(3000);
            touch(mic, MotionEvent.ACTION_UP);
            say("   voice reaches the others " + first + " ms after the button is pressed");
            until("it stops when let go", () -> !radio().recording);
            until("both have all of it", () -> whole(luna) && whole(ben));
            speech = luna.heard.get(luna.latest(Item.VOICE).id);
            check(speech.size() >= 10 && (speech.get(3)[0] >> 3 & 15) == 8, "real speech frames, " + speech.size() + " tenths of a second, " + voices(luna) + " recordings");
        });
        test("sound", () -> {
            check(Squelch.TALK.length == 76 * 32 && Squelch.HEAR.length == 118 * 32, "short walkie cues");
            for (byte[] cue : new byte[][]{Squelch.TALK, Squelch.HEAR}) {
                int peak = 0;
                for (int j = 0; j < cue.length; j += 2)
                    peak = Math.max(peak, Math.abs((short) (cue[j] & 255 | cue[j + 1] << 8)));
                check(peak > 1000 && peak < 16000, "audible static with headroom");
                check(cue[0] == 0 && cue[1] == 0 && cue[cue.length-2] == 0 && cue[cue.length-1] == 0, "smooth edges");
            }
            ByteArrayOutputStream playback = new ByteArrayOutputStream();
            Voice.Pcm speaker = Voice.withOpening((samples, count) -> {
                playback.write(samples, 0, count);
                return count;
            });
            speaker.move(new byte[0], 0);
            check(playback.size() == 0, "no static for an empty turn");
            speaker.move(new byte[]{1, 2}, 2);
            speaker.move(new byte[]{3, 4}, 2);
            byte[] expected = java.util.Arrays.copyOf(Squelch.HEAR, Squelch.HEAR.length + 4);
            for (int j = 0; j < 4; j++) expected[Squelch.HEAR.length+j] = (byte) (j+1);
            check(java.util.Arrays.equals(expected, playback.toByteArray()), "one opening, then all the speech unchanged");
            int[] at = {0}; // a clear note of 440 Hz, two seconds long, through both codecs as a voice would go
            Ear ear = new Ear(null);
            int[] n = {0};
            Voice.encode((raw, k) -> {
                if (at[0] >= 32_000) return 0;
                for (int i = 0; i + 1 < k; i += 2) {
                    int v = (int) (9000 * Math.sin(2 * Math.PI * 440 * at[0]++ / 16_000));
                    raw[i] = (byte) v;
                    raw[i + 1] = (byte) (v >> 8);
                }
                return k;
            }, () -> true, c -> ear.offer(n[0]++, c));
            ear.over(n[0]);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Voice.decode(ear, () -> false, () -> false, (raw, k) -> {
                out.write(raw, 0, k);
                return k;
            });
            byte[] raw = out.toByteArray();
            double re = 0, im = 0, all = 0;
            for (int i = 4000; i < 28_000; i++) {
                double v = (short) (raw[2 * i] & 255 | raw[2 * i + 1] << 8);
                re += v * Math.cos(2 * Math.PI * 440 * i / 16_000);
                im += v * Math.sin(2 * Math.PI * 440 * i / 16_000);
                all += v * v;
            }
            double share = 2 * (re * re + im * im) / 24_000 / all, loud = Math.sqrt(all / 24_000);
            check(raw.length >= 60_000 && loud > 3000 && share > .9, "the note comes out as it went in: " + raw.length + " bytes, " + (int) loud + " loud, " + (int) (share * 100) + "% pure");
            home();
            click(R.string.more);
            click(R.string.sound);
            until("the check ends", 40, () -> find(root(), "decoded", 1) != null);
            String report = text(find(root(), "decoded", 1));
            say("   " + report.substring(report.lastIndexOf('\n') + 1));
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)/(\\d+)").matcher(report.substring(report.indexOf("notes")));
            int played = 0;
            while (m.find()) if (Integer.parseInt(m.group(1)) >= Integer.parseInt(m.group(2)) * 9 / 10 && Integer.parseInt(m.group(2)) > 0) played++;
            check(played == 3, "the loudspeaker really played all three times");
            click(android.R.string.ok);
        });
        test("listen", () -> {
            click(R.string.rest);
            until("at rest", () -> !radio().listening);
            away();
            say(luna, 25);
            until("it rings", () -> notified(3).contains("Luna"));
            check(radio().speaking == null, "but stays silent");
            until("and waits like any message", () -> notified(2).contains(app.getString(R.string.voice_note)));
            open();
            home();
            click(R.string.listen);
            until("what was said is played", () -> radio().speaking != null);
            until("to the end", () -> radio().speaking == null);
            say(ben, 15);
            until("and the next one by itself", () -> radio().speaking != null && radio().speaking.item.author == ben.h.me);
            until("to the end", () -> radio().speaking == null);
            click(R.string.more);
            click(R.string.replay);
            until("and again if asked", () -> radio().speaking != null);
            until("to the end", () -> radio().speaking == null);
        });
        test("talk-with-keys", () -> {
            home();
            if (radio().listening) click(R.string.rest);
            until("at rest", () -> !radio().listening);
            int loud = Loud.get(app);
            keys(true, android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN);
            Thread.sleep(1500);
            check(!radio().recording && !radio().listening, "at rest the keys do not open the microphone");
            keys(false, android.view.KeyEvent.KEYCODE_VOLUME_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_UP);
            click(R.string.listen);
            until("listening", () -> radio().listening && radio().speaking == null);
            Item before = luna.latest(Item.VOICE);
            keys(true, android.view.KeyEvent.KEYCODE_VOLUME_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_UP);
            until("both keys talk", 5, () -> radio().recording);
            Thread.sleep(2000);
            keys(false, android.view.KeyEvent.KEYCODE_VOLUME_UP);
            until("until one is let go", 5, () -> !radio().recording);
            keys(false, android.view.KeyEvent.KEYCODE_VOLUME_DOWN);
            until("Luna hears it", () -> luna.latest(Item.VOICE) != before && whole(luna));
            Thread.sleep(500);
            check(Loud.get(app) == loud, "and the volume is what it was");
        });
        test("late-voice", () -> {
            home();
            if (radio().listening) click(R.string.rest);
            chat();
            home();
            away();
            Item late = luna.h.speak(Hearth.nobody());
            java.lang.reflect.Field time = Item.class.getDeclaredField("time");
            time.setAccessible(true);
            time.setLong(late, late.time - 5 * 60_000); // what she says takes five minutes to arrive
            byte[] stream = Keys.random(16);
            for (int n = 0; n < 25; n++) luna.h.piece(late, n, speech.get(n % speech.size()), stream);
            luna.h.over(late, 25, stream);
            until("a voice that comes late is not lost", () -> notified(2).contains(app.getString(R.string.voice_note)));
            open();
            chat();
            until("until somebody looks", () -> notified(2).isEmpty());
        });
        test("volume", () -> {
            home();
            android.media.AudioManager a = app.getSystemService(android.media.AudioManager.class);
            int music = android.media.AudioManager.STREAM_MUSIC, most = a.getStreamMaxVolume(music), phone = most / 5;
            a.setStreamVolume(music, phone, 0);
            Loud.set(app, 9);
            if (!radio().listening) click(R.string.listen);
            until("listening", () -> radio().listening && radio().speaking == null);
            Thread talk = new Thread(() -> {
                try {
                    say(luna, 40);
                } catch (Exception e) {
                    android.util.Log.e("lumbretest", "say", e);
                }
            });
            talk.start();
            until("a voice sounds as loud as Lumbre says", () -> radio().speaking != null && a.getStreamVolume(music) == Math.round(9 * most / 10f));
            talk.join();
            until("to the end", () -> radio().speaking == null);
            until("and the phone has its own volume again", 5, () -> a.getStreamVolume(music) == phone);
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_VOLUME_DOWN);
            until("the keys move the volume of Lumbre", 5, () -> Loud.get(app) == 8);
            sees(R.string.loud);
            check(a.getStreamVolume(music) == phone, "and not that of the phone");
            until("the slider goes away by itself", 15, () -> find(app.getString(R.string.loud)) == null);
        });
        test("signs", () -> {
            home();
            if (radio().listening) click(R.string.rest);
            until("at rest", () -> !radio().listening && radio().speaking == null);
            luna.h.ears = true;
            luna.h.hello();
            until("an ear and the internet above Luna", () -> sign(luna, Symbol.EAR) == 1 && sign(luna, Symbol.NET) > 0 && sign(luna, Symbol.BLUE) == 0);
            luna.h.ears = false;
            luna.h.hello();
            until("no ear when she rests", () -> sign(luna, Symbol.EAR) == 0);
            int voices = sign(luna, Symbol.VOICE), notes = sign(ben, Symbol.NOTE);
            say(luna, 10);
            until("one more voice above Luna", () -> sign(luna, Symbol.VOICE) == voices + 1);
            ben.h.write("¿estás?", Hearth.nobody());
            until("one more message above Ben", () -> sign(ben, Symbol.NOTE) == notes + 1);
            chat();
            home();
            until("nothing, once it is read", () -> sign(ben, Symbol.NOTE) == 0);
            click(R.string.listen);
            until("and Luna sees that we listen", () -> luna.h.tribe.get(radio().hearth.me).ears);
            click(R.string.more);
            click(R.string.signs);
            sees(app.getResources().getStringArray(R.array.signs)[2]);
            shot("signs");
            click(android.R.string.ok);
        });
    }

    /** Outside: outings, the map, and my shadow. */
    private void trails() throws Exception {
        test("late-route", () -> {
            chat();
            click(R.string.plus);
            click(R.string.personal_map);
            sees(R.string.personal_hint);
            File slow = slowRoute();
            click(R.string.navigate_back);
            sees(R.string.write);
            arrives(slow, "nothing that one can read");
            check(find(app.getString(R.string.gpx_bad)) == null, "whoever has gone elsewhere is not told about it");
            click(R.string.plus);
            click(R.string.personal_map);
            sees(R.string.personal_hint);
            File last = slowRoute();
            Activity gone = screen;
            runOnMainSync(gone::finish);
            until("Lumbre is closed", () -> gone.isDestroyed() && !Radio.screen);
            arrives(last, "nothing that one can read");
            check(radio() != null, "and it bothers nobody");
        });
        test("outing", () -> {
            android.location.LocationManager lm = app.getSystemService(android.location.LocationManager.class);
            shell("appops set app.lumbre android:mock_location allow");
            try {
                lm.removeTestProvider("gps");
            } catch (RuntimeException e) {
                // There was none.
            }
            lm.addTestProvider("gps", false, true, false, false, true, true, true, android.location.Criteria.POWER_LOW, android.location.Criteria.ACCURACY_FINE);
            lm.setTestProviderEnabled("gps", true);
            chat();
            click(R.string.plus);
            if (real) try { // only to know, and only when asked: the tests do not depend on somebody else's server
                StringBuilder names = new StringBuilder();
                for (String peak : new String[]{"santis", "matterhorn"}) for (Tiles.Place p : Tiles.find(peak, new int[]{47_370_000, 8_540_000})) names.append(p.name).append(" | ").append(p.where).append(" | ").append(p.lat).append("; ");
                names.append(Tiles.web.get(Tiles.address(14, 8622, 5754)).length).append("; ");
                for (Tiles.Place p : Tiles.find("penalara", new int[]{40_420_000, -3_700_000})) names.append(p.name).append(" | ").append(p.where).append(" | ").append(p.lat).append("; ");
                for (int[] at : new int[][]{{40_850_000, -3_956_000}, {46_560_000, 7_970_000}}) {
                    java.util.List<Spot> real = Spots.fetch(Spot.cells(java.util.Collections.singletonList(at), 0, 1).get(0));
                    int[] many = new int[4];
                    for (Spot x : real) many[x.kind]++;
                    names.append("around ").append(at[0]).append(" peaks, passes, huts, water: ").append(java.util.Arrays.toString(many));
                    for (Spot x : real) if (x.kind == Spot.HUT || x.kind == Spot.WATER && many[3]-- % 40 == 0) names.append(", ").append(x.name);
                    names.append("; ");
                }
                say("the real names: " + names + "the real map: "
                        + Tiles.web.get("https://www.ign.es/wmts/mapa-raster?layer=MTN&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0&Format=image/jpeg&TileMatrix=15&TileCol=16024&TileRow=12303").length);
            } catch (Exception e) {
                say("the real map: " + e);
            }
            Bitmap one = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            one.eraseColor(0xFFFF00FF);
            java.io.ByteArrayOutputStream pink = new java.io.ByteArrayOutputStream();
            one.compress(Bitmap.CompressFormat.PNG, 90, pink);
            Tiles.web = url -> {
                SystemClock.sleep(url.contains("namedplace") && !url.contains("filter=") ? 2500 : 300); // what is around us comes after the first word of the satellites
                if (url.contains("namedplace") && url.contains("filter=")) {
                    String filter = android.net.Uri.parse(url).getQueryParameter("filter");
                    if (filter.contains("pedro")) {
                        check(filter.equals("etiqueta ILIKE '%cerro%sa_%pedro%'"), "search by name without sending our position");
                        return ("{\"features\":[" + spot("Montaña", "Cerro San Pedro", 42.131531, -3.712891) + ","
                                + spot("Montaña", "Cerro de San Pedro", 40.729492, -3.710327) + "]}").getBytes("UTF-8");
                    }
                    return "{\"features\":[]}".getBytes("UTF-8");
                }
                if (url.contains("namedplace")) return ("{\"numberMatched\":4,\"features\":[" + (url.contains("offset=0&") ? spot("Hidrónimo puntual", "Fuente Fría", 40.8525, -3.95) + "," + spot("Edificación", "Refugio Zabala", 40.858, -3.95)
                        + "," + spot("Montaña", "Peñalara", 40.86, -3.95) + "," + spot("Paraje", "El Refugio", 40.8501, -3.95) : "") + "]}").getBytes("UTF-8");
                return url.contains("candidates") ? "[{\"address\":\"El Alto\",\"muni\":\"Rascafría\",\"province\":\"Madrid\",\"lat\":40.85,\"lng\":-3.956},{\"address\":null}]".getBytes("UTF-8") : pink.toByteArray();
            };
            int[] colmenar = {40_659_000, -3_767_000};
            for (String query : new String[]{"cerro san pedro", "Cerro de San Pedro"}) {
                Tiles.Place first = Tiles.find(query, colmenar).get(0);
                check(first.lat == 40_729_492 && first.lon == -3_710_327 && first.distance < 10_000, "the summit by Colmenar Viejo");
            }
            click(R.string.personal_map);
            sees(R.string.personal_hint);
            runOnMainSync(() -> ((MapView) viewOf(R.string.pick_place)).go(40.659, -3.767, 12));
            type(R.string.where_to, "cerro san pedro");
            click("Cerro de San Pedro", 1);
            click(R.string.garmin);
            sees("40.729492, -3.710327");
            click(app.getString(android.R.string.cancel));
            check(find(app.getString(R.string.set_off)) == null, "no start button on the personal map");
            type(R.string.where_to, "alto");
            click("El Alto", 1);
            pointLink();
            click(R.string.navigate_back);
            sees(R.string.write);
            check(radio().hearth.outings.outing() == null && luna.latest(Item.OUTING) == null, "no outing for anyone");
            click(R.string.plus);
            click(R.string.outing);
            sees(R.string.pick_place);
            type(R.string.where_to, "alto");
            click("El Alto", 1);
            click(R.string.garmin);
            sees("40.850000, -3.956000");
            sees(R.string.point_maps_help);
            click(R.string.point_gpx);
            sees(R.string.waypoint_help);
            type(R.string.waypoint_name, "Peña & <Sol>");
            Instrumentation.ActivityMonitor picker = new Instrumentation.ActivityMonitor() {
                @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                    if (!Intent.ACTION_CREATE_DOCUMENT.equals(intent.getAction())) return null;
                    return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
                }
            };
            addMonitor(picker);
            try {
                click(R.string.save);
                until("asked for a file", () -> picker.getHits() == 1);
            } finally {
                removeMonitor(picker);
            }
            check(radio().hearth.outings.outing() == null, "copying a point never starts tracking");
            String xml = Waypoint.gpx(new int[]{-1, 7_000_001}, "Peña & <Sol>");
            check(xml.contains("<wpt lat=\"-0.000001\" lon=\"7.000001\"><name>Peña &amp; &lt;Sol&gt;</name></wpt>"), "one GPX waypoint");
            check(!xml.contains("<trk") && Waypoint.gpx(new int[]{0, 0}, "").contains("<name>Lumbre</name>"), "no track or implicit name");
            click(R.string.pin_end);
            click(R.string.set_off);
            sees(app.getString(R.string.outing_help).split("\n")[0]);
            click(app.getString(android.R.string.cancel));
            type(R.string.where_to, "Al monte");
            StringBuilder gpx = new StringBuilder("<gpx><trk><name>Otro</name><trkseg>");
            for (int n = 0; n <= 80; n++) gpx.append("<trkpt lat='").append(40.85 + n / 2000.).append("' lon='").append(-3.95 + n / 3000.).append("'><ele>").append(1800 + Math.round(600 * Math.sin(n / 80. * Math.PI) + 40 * Math.sin(n / 4.))).append("</ele></trkpt>");
            File file = new File(app.getCacheDir(), "way.gpx");
            Files.write(file.toPath(), gpx.append("</trkseg></trk></gpx>").toString().getBytes("UTF-8"));
            File slow = slowRoute(); // chosen first, and read last
            runOnMainSync(() -> ((MainActivity) screen).onActivityResult(4, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(file))));
            until("the route is on the map", () -> find(root(), "5.0 km", 1) != null);
            file.delete();
            arrives(slow, "<gpx><trk><name>Lejos</name><trkseg><trkpt lat='41.85' lon='-3.95'/><trkpt lat='41.95' lon='-3.85'/></trkseg></trk></gpx>");
            click(R.string.garmin);
            clickStart(app.getString(R.string.pin_end));
            sees("40.890000, -3.923333");
            click(app.getString(android.R.string.cancel));
            click(R.string.set_off);
            sees(app.getString(R.string.outing_help).split("\n")[0]);
            click(R.string.set_off);
            until("Luna knows where we are going", () -> luna.latest(Item.OUTING) != null && luna.latest(Item.OUTING).text.equals("Al monte"));
            Item trip = luna.latest(Item.OUTING);
            until("to which place", () -> luna.h.outings.walk(trip).goal != null && luna.h.outings.walk(trip).goal[0] > 40_860_000);
            until("and she could be warned", () -> Boolean.TRUE.equals(radio().hearth.outings.walk(radio().hearth.outings.outing()).guards.get(luna.h.me)));
            until("and by which way", () -> luna.h.outings.walk(trip).plan != null && luna.h.outings.walk(trip).plan.steep());
            until("and where we are", () -> {
                android.location.Location l = new android.location.Location("gps");
                l.setLatitude(40.85);
                l.setLongitude(-3.95);
                l.setAccuracy(5);
                l.setTime(System.currentTimeMillis());
                l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
                lm.setTestProviderLocation("gps", l);
                Thread.sleep(1000);
                return luna.h.outings.walk(trip).points.size() > 0;
            });
            check(luna.h.outings.walk(trip).points.firstEntry().getValue()[0] == 40_850_000, "the very place");
            test("waits-in-a-place", () -> {
                luna.h.write("mind the dog", java.util.Collections.singleton(radio().hearth.me));
                Item dog = luna.h.story.all().stream().filter(i -> i.text.equals("mind the dog")).findFirst().get();
                until("her words are here", () -> radio().hearth.story.get(dog.id) != null);
                check(luna.h.pins.put(dog, new int[]{40_850_400, -3_950_000}, 100), "Luna leaves them 44 m from here");
                until("and we know where", () -> radio().hearth.pins.list().size() == 1);
                away();
                NotificationManager nm = app.getSystemService(NotificationManager.class);
                android.service.notification.StatusBarNotification[] notice = {null};
                until("it is said when we are there", () -> {
                    android.location.Location l = new android.location.Location("gps");
                    l.setLatitude(40.85);
                    l.setLongitude(-3.95);
                    l.setAccuracy(5);
                    l.setTime(System.currentTimeMillis());
                    l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
                    lm.setTestProviderLocation("gps", l);
                    Thread.sleep(500);
                    for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) if (n.getId() == 13 && n.getTag() != null && n.getTag().endsWith(" " + dog.id)) notice[0] = n;
                    return notice[0] != null;
                });
                String all = "" + notice[0].getNotification().extras.getCharSequence(android.app.Notification.EXTRA_TITLE) + notice[0].getNotification().extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT);
                check(all.contains("Luna") && !all.contains("dog"), "who, but not what: it was only for us");
                notice[0].getNotification().contentIntent.send();
                sees("mind the dog");
                sees(R.string.pin_talk);
                shot("waits");
                nm.notify(notice[0].getTag(), 13, notice[0].getNotification()); // as if nobody had tapped it
                until("the notice is there", () -> java.util.Arrays.stream(nm.getActiveNotifications()).anyMatch(n -> n.getId() == 13));
                luna.h.pins.put(dog, new int[]{40_850_400, -3_950_000}, 0);
                until("and goes away when she takes it back", () -> java.util.Arrays.stream(nm.getActiveNotifications()).noneMatch(n -> n.getId() == 13));
                back();
                home();
            });
            guide(lm);
            for (int n = 1; n < 40; n++) radio().hearth.outings.here(trip.time + 100_000 + n * 1000, 40.85 + n / 2000., -3.95 + n / 3000. + (n % 7) / 4000.);
            until("the whole way", () -> luna.h.outings.walk(trip).points.size() > 38);
            wait("Al monte", 2);
            until("the mountain is over the conversation", () -> find(root(), "of 5.0 km", 1) != null);
            click(R.string.strip_off);
            until("until we put it away", () -> find(root(), "of 5.0 km", 1) == null);
            until("the map is in the bubble", () -> {
                Bitmap b = ui.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false);
                int seen = 0;
                for (int y = 0; y < b.getHeight(); y += 8) for (int x = 0; x < b.getWidth(); x += 8) if (b.getPixel(x, y) == 0xFFFF00FF) seen++;
                return seen > 200;
            });
            clickStart("Al monte");
            click(R.string.details);
            sees(R.string.on_map);
            if (Build.VERSION.SDK_INT >= 31) {
                check(radio().headset == null, "an outing alone cannot arm the microphone");
                sees(R.string.buds);
                headsetKeys();
                if (Headset.find(app.getSystemService(android.media.AudioManager.class)) == null) {
                    click(R.string.buds);
                    click(R.string.buds_test);
                    sees(R.string.buds_test_help);
                    check(!radio().recording && radio().headset == null, "button test never arms the microphone");
                    click(app.getString(android.R.string.ok));
                    click(R.string.buds);
                    click(R.string.buds_arm);
                    sees(R.string.buds_missing);
                    click(app.getString(android.R.string.ok));
                    check(!radio().recording && radio().headset == null, "no fallback to phone microphone");
                }
            }
            click(R.string.strip_on);
            back();
            until("and it comes back", () -> find(root(), "of 5.0 km", 1) != null);
            test("my-shadow", () -> shadow(lm, trip));
            chat();
            wait("Al monte", 2);
            clickStart("Al monte");
            click(R.string.im_back);
            until("Luna knows that we are back", () -> luna.h.outings.walk(trip).over && radio().hearth.outings.outing() == null);
            sees(app.getString(R.string.back_since, "").trim());
            back();
            lm.removeTestProvider("gps");
        });
        test("stop-sharing", () -> {
            home();
            Item trip = radio().hearth.outings.go("a wrong person", System.currentTimeMillis() + 3_600_000, java.util.Collections.singleton(luna.h.me));
            radio().hearth.outings.here(System.currentTimeMillis() + 1000, 40.85, -3.95);
            Radio.walk(app);
            String seen = app.getString(R.string.share_on, "Luna");
            sees(seen);
            until("Luna sees us", () -> luna.latest(Item.OUTING) != null && luna.latest(Item.OUTING).id == trip.id && luna.h.outings.walk(luna.latest(Item.OUTING)).points.size() > 0);
            until("the notification says it too", () -> { // Android 16 adds one of its own for the group, which may have the same number
                for (StatusBarNotification n : app.getSystemService(NotificationManager.class).getActiveNotifications())
                    if (seen.equals(String.valueOf(n.getNotification().extras.get(android.app.Notification.EXTRA_TITLE))) && n.getNotification().actions.length == 3) return true;
                return false;
            });
            chat();
            sees(seen);
            click(R.string.share_off);
            click(R.string.share_yes);
            until("it is gone from her phone", () -> luna.latest(Item.OUTING) == null || luna.latest(Item.OUTING).id != trip.id);
            check(radio().hearth.outings.outing() == null, "nobody follows us any more");
            until("and nothing says so", () -> find(root(), seen, 1) == null);
            home();
            Tiles.Web real = Tiles.web; // what is around one outing arrives when we are already on another
            java.util.concurrent.CountDownLatch late = new java.util.concurrent.CountDownLatch(1);
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            nm.cancel(10);
            try {
                Tiles.web = url -> {
                    if (!url.contains("namedplace")) return real.get(url);
                    try {
                        late.await(30, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        throw new java.io.IOException(e);
                    }
                    return ("{\"numberMatched\":1,\"features\":[" + (url.contains("offset=0&") ? spot("Hidrónimo puntual", "Fuente Lejana", 42.002, -4) : "") + "]}").getBytes("UTF-8");
                };
                int[] far = {42_000_000, -4_000_000};
                Item one = radio().hearth.outings.go("one", System.currentTimeMillis() + 3_600_000, java.util.Collections.singleton(luna.h.me));
                radio().nearby(far);
                radio().hearth.outings.back(one, System.currentTimeMillis() + 3_600_000, true);
                Item two = radio().hearth.outings.go("two", System.currentTimeMillis() + 3_600_000, java.util.Collections.singleton(luna.h.me));
                check(two != null, "one is over, and the other begins");
                late.countDown();
                Thread.sleep(3000);
                check(!notified(10).contains("Fuente Lejana"), "it does not know yet where it is");
                radio().nearby(far);
                until("now it does", () -> notified(10).contains("Fuente Lejana"));
                radio().hearth.outings.back(two, System.currentTimeMillis() + 3_600_000, true);
            } finally {
                Tiles.web = real;
                nm.cancel(10);
            }
        });
    }

    /** What a family does with it, besides the parts above. */
    private void day() throws Exception {
        Tiles.web = url -> { throw new java.io.IOException("offline"); }; // no test needs the server of somebody else
        test("family-first", () -> {
            open();
            sees(R.string.everybody);
            sees(R.string.write);
        });
        test("chat-back", () -> {
            click(R.string.navigate_back);
            sees(R.string.more);
            click(R.string.messages);
            sees(R.string.write);
            back();
            sees(R.string.more);
        });
        test("unread-badge", () -> {
            android.content.res.Configuration config = new android.content.res.Configuration(app.getResources().getConfiguration());
            config.fontScale = 2f;
            config.screenWidthDp = 320;
            android.content.Context narrow = app.createConfigurationContext(config);
            runOnMainSync(() -> {
                RoundButton.Badge badge = new RoundButton.Badge(narrow);
                int side = Math.round(32 * narrow.getResources().getDisplayMetrics().density);
                badge.layout(0, 0, side, side);
                for (int n : new int[]{1, 12, 100}) {
                    badge.show(n);
                    Bitmap image = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
                    badge.draw(new android.graphics.Canvas(image));
                    check(badge.label.equals(n > 99 ? "99+" : Integer.toString(n)), "badge label");
                    check(narrow.getString(R.string.unread_badge, n).contentEquals(badge.getContentDescription()), "full count spoken");
                    boolean ink = false;
                    for (int y = 0; y < side; y++) for (int x = 0; x < side; x++)
                        if (image.getPixel(x, y) == 0xFFFFFFFF) {
                            ink = true;
                            check(Math.hypot(x - side/2f, y - side/2f) < side*.49, "digits fit");
                        }
                    check(ink, "digits drawn");
                }
            });
        });
        test("text-everybody", () -> {
            chat();
            type(R.string.write, "hola familia");
            click(R.string.send);
            until("it reaches both", () -> luna.texts().contains("hola familia") && ben.texts().contains("hola familia"));
            sees(R.string.reached_all);
            click(R.string.plus);
            click(R.string.im_ok);
            until("the quick answer too", () -> ben.texts().contains(app.getString(R.string.im_ok)));
        });
        test("text-receive", () -> {
            luna.h.write("hola mamá", Hearth.nobody());
            sees("hola mamá");
            away();
            ben.h.write("¿cenamos?", Hearth.nobody());
            until("a notification with the words", () -> notified(2).contains("¿cenamos?"));
            open();
            chat();
            sees("¿cenamos?");
        });
        test("notifications", () -> {
            until("what is read has no notification", () -> notified(2).isEmpty());
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            check(nm.getNotificationChannel("on") == null && !nm.getNotificationChannel("still").canShowBadge(), "the one that is always there does not count on the icon");
            away();
            ben.h.write("uno", Hearth.nobody());
            luna.h.write("dos", Hearth.nobody());
            until("one notification that counts both", () -> notified(2).contains("#2") && notified(2).split("\n").length == 1);
            luna.h.write("solo tú", Collections.singleton(radio().hearth.me));
            until("and another one for what is private", () -> notified(2).split("\n").length == 2 && notified(2).contains("#1"));
            open();
            chat();
            sees("dos");
            until("read here, gone there", () -> !notified(2).contains("#2") && notified(2).contains("#1"));
            home();
            ben.h.write("tres", Hearth.nobody());
            until("with Lumbre open it is noted too", () -> notified(2).contains("tres"));
            pick(luna);
            click(R.string.messages);
            sees("solo tú");
            until("only what is left", () -> notified(2).split("\n").length == 1 && notified(2).contains("tres"));
            home();
            chat();
            until("nothing is left", () -> notified(2).isEmpty());
            home();
        });
        test("private-message", () -> {
            home();
            pick(luna);
            sees(app.getString(R.string.only_for, "Luna"));
            click(R.string.messages);
            type(app.getString(R.string.write_to, "Luna"), "solo para ti");
            click(R.string.send);
            until("Luna reads it", () -> luna.texts().contains("solo para ti"));
            home();
            away();
            luna.h.write("secreto", Collections.singleton(radio().hearth.me));
            until("a notification", () -> notified(2).contains(app.getString(R.string.private_note)));
            check(!notified(2).contains("secreto"), "private words stay out of the notification");
            Thread.sleep(3000);
            check(!ben.texts().contains("solo para ti") && !ben.texts().contains("secreto"), "Ben sees nothing");
        });
        test("private-notification", () -> {
            android.app.PendingIntent tap = null;
            for (StatusBarNotification n : app.getSystemService(NotificationManager.class).getActiveNotifications())
                if (n.getId() == 2) tap = n.getNotification().contentIntent;
            check(tap != null, "notification opens a conversation");
            app.startActivity(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            until("activity visible", () -> Radio.screen);
            home();
            tap.send();
            sees("secreto");
            sees("solo para ti");
            check(find("hola familia") == null, "only the private conversation");
        });
        test("faces", () -> {
            home();
            FireView fire = ((MainActivity) screen).fires.getFire();
            runOnMainSync(() -> fire.onPick.accept((long) luna.h.me));
            sees(app.getString(R.string.only_you, "Luna"));
            type(app.getString(R.string.write_to, "Luna"), "a medias");
            sees(R.string.send);
            clickStart(app.getString(R.string.everybody));
            sees(R.string.write);
            check(find("a medias") == null, "words for one person do not follow us to everybody");
            sees(R.string.hold);
            ben.h.write("¿vienes?", Collections.singleton(radio().hearth.me));
            sees("Ben. " + app.getString(R.string.unread_badge, 1));
            clickStart("Ben");
            sees("¿vienes?");
            sees(app.getString(R.string.hold_to, "Ben"));
            sees(app.getString(R.string.write_to, "Ben"));
            clickStart("Luna");
            sees("a medias");
            type(app.getString(R.string.write_to, "Luna"), "");
            click(R.string.navigate_back);
            sees(R.string.tap_face);
            check(chosen().isEmpty(), "at the fire we speak to everybody");
            pick(luna);
            pick(ben);
            check(chosen().size() == 2, "hold to choose several");
            click(R.string.messages);
            type(app.getString(R.string.write_to, names()), "a los dos");
            click(R.string.send);
            until("both have it, and it is not for the family", () -> luna.latest(Item.TEXT).text.equals("a los dos") && !luna.latest(Item.TEXT).family
                    && ben.latest(Item.TEXT).text.equals("a los dos"));
        });
        test("plans", () -> {
            chat();
            click(R.string.plans);
            sees(R.string.no_tasks);
            type(R.string.new_task, "comprar pan");
            click(R.string.add);
            until("Luna has it", () -> luna.h.tasks.of(0).size() == 1 && luna.h.tasks.of(0).get(0).text().equals("comprar pan"));
            luna.h.tasks.write(luna.h.tasks.of(0).get(0), Task.WHO, Task.number(radio().hearth.me));
            sees(R.string.me);
            click("comprar pan");
            until("ticked for everybody", () -> luna.h.tasks.of(0).get(0).done());
            click(R.string.calendar);
            sees(R.string.no_days);
            sees(app.getString(R.string.who_will, app.getString(R.string.everybody)));
            String today = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG));
            click(today);
            sees(R.string.free_day);
            type(R.string.new_event, "dentista");
            click(R.string.add);
            clickStart(app.getString(R.string.which_hour));
            click(android.R.string.ok); // noon
            until("the clock is gone", () -> find(root(), app.getString(R.string.which_hour) + ": 12", 1) != null);
            click(android.R.string.ok);
            until("with its day and hour", () -> luna.h.tasks.of(0).stream().anyMatch(t -> t.text().equals("dentista") && t.event() && t.day() != 0 && t.hour() == 12 * 60));
            back();
            sees(R.string.write);
            home();
            until("the drawer is also at the fire", () -> find(root(), app.getString(R.string.plans), 1) != null);
            Task old = luna.h.tasks.add(Hearth.nobody()), secret = luna.h.tasks.add(java.util.Collections.singleton(radio().hearth.me));
            for (Task one : new Task[]{old, secret}) {
                java.time.LocalDate d = java.time.LocalDate.now().plusDays(one == old ? -40 : 0);
                luna.h.tasks.write(one, Task.TEXT, Tasks.text(one == old ? "fiesta" : "regalo"));
                luna.h.tasks.write(one, Task.EVENT, Task.flag(true));
                luna.h.tasks.write(one, Task.DAY, Task.number(d.getYear() * 10_000 + d.getMonthValue() * 100 + d.getDayOfMonth()));
            }
            clickStart(app.getString(R.string.plans));
            sees(R.string.everything);
            click(R.string.calendar);
            shot("everything");
            below("regalo");
            below(app.getString(R.string.only_you_and, "Luna")); // whose it is stands with it
            below("dentista");
            click(R.string.earlier_plans);
            below("fiesta"); // what is over stays
            click("Luna");
            sees(app.getString(R.string.who_will, "\ud83d\udd12 " + app.getString(R.string.only_you_and, "Luna")));
            below("regalo");
            shot("one-place");
            until("only what is between the two", () -> find(root(), "dentista", 0) == null);
            click(R.string.everything);
            type(R.string.new_event, "cena");
            clickStart(app.getString(R.string.who_will, app.getString(R.string.everybody)));
            sees(R.string.whom_for);
            click("\ud83d\udd12 " + app.getString(R.string.only_you_and, "Luna"));
            click(R.string.add);
            click(android.R.string.ok);
            until("only for Luna", () -> luna.h.tasks.everything().stream().anyMatch(t -> t.text().equals("cena") && !t.family && t.list.length == 2));
            click(R.string.tasks);
            shot("tasks");
            shut();
            chat();
            clickStart(app.getString(R.string.plans));
            click(R.string.calendar);
            below("regalo"); // the tribe has everything of ours in it, also what is between two
            shot("tribe");
            back();
            sees(R.string.write);
            home();
            away();
            Task t = luna.h.tasks.add(Hearth.nobody());
            luna.h.tasks.write(t, Task.TEXT, Tasks.text("regar"));
            luna.h.tasks.write(t, Task.WHO, Task.number(radio().hearth.me));
            until("a notification says what is ours", () -> notified(6).contains("regar"));
            Task ours = luna.h.tasks.add(Collections.singleton(radio().hearth.me));
            luna.h.tasks.write(ours, Task.TEXT, Tasks.text("sorpresa para Ben"));
            luna.h.tasks.write(ours, Task.WHO, Task.number(radio().hearth.me));
            until("and that there is something private", () -> notified(6).contains(app.getString(R.string.private_task)));
            check(!outside("sorpresa"), "but not what it is");
            luna.h.tasks.write(ours, Task.DROP, Task.flag(true));
            open();
        });
        test("shopping", () -> {
            home();
            clickStart(app.getString(R.string.plans));
            click(R.string.shopping);
            sees(R.string.no_shopping);
            type(R.string.new_product, "2 milk, bread");
            click(R.string.add);
            until("Luna has both", () -> luna.h.tasks.of(0).stream().filter(t -> t.shop() && !t.done()).count() == 2);
            sees("milk  \u00b7  2");
            sees(app.getResources().getStringArray(R.array.sections)[2]);
            shot("shopping");
            type(R.string.new_product, "3 tomat");
            click("tomatoes");
            sees("tomatoes  \u00b7  3");
            click("bread");
            until("in the basket for everybody", () -> luna.h.tasks.of(0).stream().anyMatch(t -> t.text().equals("bread") && t.done() && t.bought().length == 1));
            sees(R.string.in_basket);
            sees(R.string.shop_cost);
            Shop.Product milk = null;
            for (Shop.Product p : Shop.products(luna.h.tasks.of(0), new java.util.TreeMap<>())) if (p.name.equals("milk")) milk = p;
            int today = (int) java.time.LocalDate.now().toEpochDay();
            for (int ago : new int[]{21, 14, 7}) {
                luna.h.tasks.bought(milk, true, today - ago);
                milk.days = Shop.bought(milk.days, today - ago);
            }
            click(app.getString(R.string.due, "milk", 7));
            until("one tap, and it is on the list again", () -> luna.h.tasks.of(0).stream().anyMatch(t -> t.text().equals("milk") && !t.done()));
            click(R.string.tasks);
            until("and not among the tasks", () -> find(root(), "milk", 0) == null);
            shut();
        });
        test("bring", () -> {
            chat();
            type(R.string.write, "bring: eggs, 2 juice");
            click(R.string.to_list);
            until("on Luna's list", () -> luna.h.tasks.of(0).stream().anyMatch(t -> t.shop() && t.text().equals("juice") && t.amount().equals("2")));
            until("and said in the conversation", () -> luna.texts().contains(Shop.CART + "eggs, 2 juice"));
            click(Shop.CART + "eggs, 2 juice");
            sees("juice  \u00b7  2");
            back();
            type(R.string.write, "I bring: nothing");
            click(R.string.send);
            until("any other message is only a message", () -> luna.texts().contains("I bring: nothing"));
        });
        test("plugins", () -> {
            home();
            click(R.string.more);
            click(R.string.plugins);
            sees(R.string.plugins_help);
            sees(R.string.airthings_about);
            check(Plugin.ALL.stream().allMatch(p -> p.mine(radio().here).isEmpty()), "nothing is on by itself");
            java.util.Map<Integer, Integer> air = new java.util.TreeMap<>();
            air.put(Thing.RADON, 80_00);
            air.put(Thing.TEMPERATURE, 21_50);
            luna.h.things.say(5, "Dormitorio", air);
            sees("Dormitorio");
            sees(app.getString(R.string.says_radon, "80"));
            sees(app.getString(R.string.says_temperature, String.format("%.1f", 21.5)));
            away();
            air.put(Thing.RADON, 410_00);
            luna.h.things.say(5, "Dormitorio", air);
            until("too much radon is said at once", () -> notified(7).contains("Dormitorio") && notified(7).contains("410"));
            open();
            home();
            click(R.string.more);
            click(R.string.plugins);
            sees(R.string.radon_help);
            luna.h.things.remove(5);
            until("and gone when Luna takes it away", () -> find("Dormitorio") == null);
            back();
            sees(R.string.more);
        });
        test("shared-costs", () -> {
            home();
            clickStart(app.getString(R.string.plans));
            click(R.string.costs);
            sees(R.string.no_costs);
            type(R.string.new_cost, "cena");
            click(R.string.add);
            type(R.string.price, "30.00");
            click(android.R.string.ok);
            until("everybody knows", () -> ben.h.tasks.accounts(0).size() == 1);
            int people = radio().hearth.others().size() + 1;
            check(ben.h.tasks.accounts(0).get(0).balances.get(ben.h.me) == -30_00 / people, "Ben owes his part");
            sees(R.string.to_settle);
            Tasks.Account all = ben.h.tasks.accounts(0).get(0);
            for (Costs.Payment p : all.payments) if (p.from != ben.h.me) luna.h.tasks.write(new Task(p.from, all.family, all.list), Task.PAID, Task.paid(p.from, p.to, p.cents));
            until("Luna has paid", () -> radio().hearth.tasks.accounts(0).get(0).payments.size() == 1);
            click(R.string.is_paid);
            sees(app.getString(R.string.paid_sure, "Ben", app.getString(R.string.me), Costs.show(30_00 / people)));
            click(R.string.is_paid);
            sees("\u2713  " + app.getString(R.string.even));
            shot("costs");
            until("on every phone", () -> luna.h.tasks.accounts(0).get(0).payments.isEmpty() && ben.h.tasks.accounts(0).get(0).payments.isEmpty());
            click(R.string.purse_new);
            sees(R.string.purse_who);
            click("Ben");
            click("Luna");
            click(android.R.string.ok);
            sees(R.string.purse_keeper);
            click("Luna");
            click(R.string.count_one);
            until("they pay together", () -> Tasks.purses(ben.h.tasks.of(0), all.list).size() == 1);
            shut();
        });
        test("spent", () -> {
            home();
            Meter m = Radio.meter;
            check(m.how(Meter.Times.PULSE) > 0 && m.how(Meter.Times.CAME) > 0 && m.how(Meter.Times.SENT) > 0 && m.how(Meter.Times.CONNECTED) > 0, "it has counted all this time");
            click(R.string.more);
            click(R.string.drain);
            until("the battery, and what Lumbre did", () -> find(app.getString(R.string.drain_again)) != null);
            shot("spent");
            click(R.string.drain_again);
            until("from zero", () -> SystemClock.elapsedRealtime() - m.getSince() < 20_000);
            check(m.how(Meter.While.LINKED, SystemClock.elapsedRealtime()) < 20_000, "also what goes on");
        });
        test("animals-grow", () -> {
            home();
            check(radio().hearth.bond(luna.h.me).size == Bond.SMALL, "it begins small");
            Hearth h = radio().hearth;
            java.util.List<Item> old = new java.util.ArrayList<>();
            synchronized (h) { // as if we had talked for a month, until some weeks ago
                for (int day = 21; day < 51; day++) for (int by : new int[]{h.me, luna.h.me}) for (int n = 0; n < 3; n++) {
                    Item i = h.item(Item.TEXT, java.util.Collections.singleton(luna.h.me));
                    i.author = by;
                    i.text = "hola";
                    i.time = System.currentTimeMillis() - day * Keys.DAY - n;
                    h.story.add(i);
                    old.add(i);
                }
            }
            check(h.bond(luna.h.me).size == Bond.LARGE, "it has grown");
            runOnMainSync(() -> Radio.watcher.run());
            until("and is drawn so", () -> seat(luna).size == Bond.LARGE && seat(ben).size == Bond.SMALL);
            shot("fire");
            int talked = h.bond(luna.h.me).hunger; // we have said things to Luna in this very test
            check(talked == Bond.FED && sign(luna, Symbol.HUNGRY) == 0, "and is not hungry");
            click(R.string.more);
            click(R.string.signs);
            click(R.string.grow);
            click(android.R.string.ok);
            until("switched off, all are the same", () -> seat(luna).size == Bond.MEDIUM);
            synchronized (h) {
                check(h.days.all().isEmpty(), "and the days are forgotten");
            }
            click(R.string.more);
            click(R.string.signs);
            click(R.string.grow);
            click(android.R.string.ok);
            until("and on again", () -> seat(luna).size == Bond.LARGE);
            until("Luna says that she is here", 60, () -> luna.here != null);
            java.lang.reflect.Method take = Radio.class.getDeclaredMethod("take", byte[].class, Object.class);
            take.setAccessible(true);
            check(h.days.all().isEmpty(), "over the internet nobody is seen");
            take.invoke(radio(), luna.here, new Object()); // as it comes over Bluetooth
            until("a phone next to us counts as seen", () -> {
                synchronized (h) {
                    return h.days.all().containsKey(luna.h.me) && h.days.all().size() == 1;
                }
            });
            synchronized (h) {
                for (Item i : old) h.story.delete(i);
            }
            check(h.bond(luna.h.me).size == Bond.SMALL, "what is deleted no longer counts");
        });
        test("photo-send", () -> {
            chat();
            click(R.string.plus);
            click(R.string.camera);
            sees(R.string.gallery);
            Thread.sleep(3000);
            click(R.string.camera);
            click(R.string.send);
            until("Luna has the photo", () -> luna.latest(Item.PHOTO) != null && luna.latest(Item.PHOTO).whole);
            byte[] jpeg = bytes(luna, luna.latest(Item.PHOTO));
            Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            check(b != null && b.getWidth() > 300, "and it is a picture");
        });
        test("video-send", () -> {
            chat();
            click(R.string.plus);
            click(R.string.camera);
            sees(R.string.gallery);
            Thread.sleep(3000);
            View shutter = viewOf(R.string.camera);
            touch(shutter, MotionEvent.ACTION_DOWN);
            Thread.sleep(4000);
            touch(shutter, MotionEvent.ACTION_UP);
            click(R.string.send);
            until("Luna has the video", 120, () -> luna.latest(Item.VIDEO) != null && luna.latest(Item.VIDEO).whole);
            File f = new File(dir("film"), "film.mp4");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(bytes(luna, luna.latest(Item.VIDEO)));
            }
            MediaMetadataRetriever m = new MediaMetadataRetriever();
            m.setDataSource(f.getPath());
            int ms = Integer.parseInt(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            check(ms > 1500 && "yes".equals(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)), "and it plays, " + ms + " ms");
            check(films() == 0, "no open copy stays behind");
        });
        test("two-videos", () -> {
            if (Build.VERSION.SDK_INT < 29) return;
            File whole = new File(dir("whole"), "whole.mp4"), silent = new File(dir("silent"), "silent.mp4");
            Files.write(whole.toPath(), bytes(luna, luna.latest(Item.VIDEO)));
            silence(whole, silent);
            check(tracks(whole) == 2 && tracks(silent) == 1, "one with sound and one without");
            android.net.Uri a = toGallery(whole), b = toGallery(silent);
            long before = luna.latest(Item.VIDEO).id;
            try {
                chat();
                runOnMainSync(() -> ((MainActivity) screen).onActivityResult(1, Activity.RESULT_OK, new Intent().setData(a)));
                sees(R.string.discard);
                runOnMainSync(() -> { // the second is copied while the first waits to be sent
                    ((MainActivity) screen).onActivityResult(1, Activity.RESULT_OK, new Intent().setData(b));
                    SystemClock.sleep(3000);
                    java.util.ArrayList<View> send = new java.util.ArrayList<>();
                    screen.getWindow().getDecorView().findViewsWithText(send, app.getString(R.string.send), View.FIND_VIEWS_WITH_TEXT);
                    send.get(0).performClick();
                });
                until("Luna has another video", 120, () -> luna.latest(Item.VIDEO).id != before && luna.latest(Item.VIDEO).whole);
                File got = new File(dir("got"), "got.mp4");
                Files.write(got.toPath(), bytes(luna, luna.latest(Item.VIDEO)));
                check(tracks(got) == 2, "it is the one that was on the screen");
                long first = luna.latest(Item.VIDEO).id;
                sees(R.string.discard);
                check(films() == 1, "the second waits for its own answer");
                back();
                until("nothing of it stays", () -> films() == 0);
                Thread.sleep(2000);
                check(luna.latest(Item.VIDEO).id == first, "and it has not gone");
                chat();
                int[] begun = {0};
                runOnMainSync(() -> { // Lumbre closes while one is being copied
                    ((MainActivity) screen).onActivityResult(1, Activity.RESULT_OK, new Intent().setData(b));
                    for (long end = SystemClock.elapsedRealtime() + 4000; begun[0] == 0 && SystemClock.elapsedRealtime() < end; begun[0] = films()) SystemClock.sleep(10);
                    screen.finish();
                });
                check(begun[0] == 1, "it had begun");
                until("a copy for nobody goes too", () -> films() == 0 && Thread.getAllStackTraces().keySet().stream().noneMatch(t -> t.getName().equals("away")));
                check(films() == 0, "for good");
                until("Lumbre is closed", () -> !Radio.screen);
            } finally {
                app.getContentResolver().delete(a, null, null);
                app.getContentResolver().delete(b, null, null);
            }
        });
        test("photo-receive", () -> {
            chat();
            Bitmap b = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888);
            b.eraseColor(0xFF3366CC);
            byte[] jpeg = Pictures.jpeg(b);
            Item sent = ben.h.share(Item.PHOTO, new ByteArrayInputStream(jpeg), jpeg.length, 1200, 900, Hearth.nobody());
            until("it comes by itself", () -> mine(sent.id) != null && mine(sent.id).whole);
            Hearth h = radio().hearth;
            byte[] got = new byte[jpeg.length];
            check(h.read(mine(sent.id), 0, got, 0, got.length) == got.length && Arrays.equals(got, jpeg), "every byte");
            Bitmap shown = Pictures.show(h, mine(sent.id), 480);
            check(shown != null && Math.abs((shown.getPixel(50, 50) & 255) - 0xCC) < 12, "and it can be seen");
            if (Build.VERSION.SDK_INT < 29) return;
            until("the picture is in the conversation", () -> Pictures.SMALL.get(sent.id) != null);
            java.util.Set<Long> before = gallery();
            List<View> pictures = new java.util.ArrayList<>();
            until("and on the screen", () -> { // the picture is ready a moment before its view
                pictures.clear();
                runOnMainSync(() -> views(screen.getWindow().getDecorView(), app.getString(R.string.photo), pictures));
                return !pictures.isEmpty();
            });
            runOnMainSync(() -> ((View) pictures.get(pictures.size() - 1).getParent()).performClick()); // the latest one
            click(R.string.save);
            until("one more picture in the gallery", () -> gallery().size() == before.size() + 1);
            java.util.Set<Long> now = gallery();
            now.removeAll(before);
            try (InputStream in = app.getContentResolver().openInputStream(android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, now.iterator().next()))) {
                byte[] saved = new byte[jpeg.length + 1];
                int n = 0;
                for (int r; n < saved.length && (r = in.read(saved, n, saved.length - n)) > 0; ) n += r;
                check(n == jpeg.length && Arrays.equals(Arrays.copyOf(saved, n), jpeg), "the very same one");
            }
            Item half = mine(sent.id).marker(); // as if the end of it were not here
            half.kind = Item.PHOTO;
            half.time = sent.time;
            half.voice = mine(sent.id).voice;
            half.key = mine(sent.id).key;
            half.size = jpeg.length + 3 * Packet.BIG;
            java.util.Set<Long> had = gallery(true);
            boolean refused = false;
            try {
                Pictures.save(app, h, half);
            } catch (Exception e) {
                refused = true;
            }
            check(refused && gallery(true).equals(had), "half a picture leaves nothing in the gallery");
        });
        test("nothing-stays", () -> { // of a screen that we have left
            home();
            java.lang.ref.WeakReference<View> fire = onScreen();
            chat();
            java.lang.ref.WeakReference<View> chat = onScreen();
            check(!gone(chat), "it is on the screen");
            until("over a conversation, the fire has gone from memory", () -> gone(fire));
            click(R.string.navigate_back);
            click(R.string.more); // the keyboard looks elsewhere
            back();
            until("and at the fire, the conversation", () -> gone(chat));
        });
        test("export", () -> {
            say(luna, 25);
            until("her voice is here", () -> radio().hearth.story.all().stream().anyMatch(i -> i.kind == Item.VOICE && i.whole));
            home();
            shell("rm -rf /sdcard/Pictures/Lumbre");
            click(R.string.more);
            click(R.string.take);
            sees(R.string.take_words);
            shot("export");
            click(R.string.take_where);
            sees(R.string.take_lock); // no lock, no export
            click(android.R.string.ok);
            check(shell("ls /sdcard/Pictures").indexOf("Lumbre\n") < 0 || shell("find /sdcard/Pictures/Lumbre -name *.html").isEmpty(), "nothing has left");
            shell("locksettings set-pin 1234");
            try {
                export(luna);
            } finally {
                shell("locksettings clear --old 1234");
            }
        });
        test("installer", () -> {
            home();
            Update.install(screen, Files.readAllBytes(new File(app.getApplicationInfo().sourceDir).toPath()));
            until("Android asks whether to install it", () -> root() != null && String.valueOf(root().getPackageName()).contains("packageinstaller"));
            ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
            until("and it goes no further", () -> root() != null && "app.lumbre".contentEquals(root().getPackageName()));
        });
        test("update-tribe", () -> {
            byte[] apk = Files.readAllBytes(new File(app.getApplicationInfo().sourceDir).toPath());
            int here = Vault.version(app);
            boolean[] other = {true};
            Update.web = url -> url.contains("/commits") ? "[]".getBytes("UTF-8") : url.contains("/releases?") ? ("[{\"tag_name\":\"v1." + here + "\"}]").getBytes("UTF-8")
                    : other[0] ? new byte[]{1} : apk;
            home();
            click(R.string.more);
            click(R.string.guard);
            sees("Luna: " + app.getString(R.string.guard_unknown));
            click(R.string.guard_approve);
            sees(R.string.up_wrong);
            click(android.R.string.ok);
            check(luna.h.approved() == null, "another file is not sent to anybody");
            other[0] = false;
            click(R.string.more);
            click(R.string.guard);
            click(R.string.guard_approve);
            until("the tribe hears of it", () -> luna.h.approved() != null && luna.h.approved().hash.equals(Update.hash(apk)));

            radio().hearth.appoint(luna.h.me, true);
            until("Luna is an admin", () -> luna.h.admin());
            until("she sees our version", () -> luna.h.version(radio().hearth.me) == here);
            Vault.prefs(app).edit().remove("offered").commit();
            luna.h.approve(new Approval(here + 1, "ab".repeat(32)));
            sees(R.string.up_ready);
            click(R.string.later);
            if (app.getPackageManager().canRequestPackageInstalls()) {
                away();
                Vault.prefs(app).edit().putBoolean("resume", true).commit(); // as when Android closed us in the middle
                open();
                until("it goes on by itself, and another file is not installed", () -> find(root(), app.getString(R.string.up_wrong), 1) != null);
                click(android.R.string.ok);
            }
            radio().hearth.appoint(luna.h.me, false);
            until("and all is as before", () -> !luna.h.admin() && radio().hearth.approved().version == here);
        });
        test("update-states", () -> {
            byte[] apk = Files.readAllBytes(new File(app.getApplicationInfo().sourceDir).toPath());
            int here = Vault.version(app);
            String[] change = new String[3];
            for (int n = 0; n < 3; n++) change[n] = "{\"sha\":\"c" + n + "\",\"author\":{\"login\":\"claude\"},\"commit\":{\"author\":{\"name\":\"x\"},\"message\":\"change number " + n + "\",\"verification\":{\"verified\":true}}}";
            int[] latest = {here};
            Update.web = url -> url.contains("/commits") ? ("[" + change[2] + "," + change[1] + "," + change[0] + "]").getBytes("UTF-8")
                    : url.contains("/releases?") ? ("[{\"tag_name\":\"v1." + latest[0] + "\",\"target_commitish\":\"c" + (latest[0] - here) + "\"}]").getBytes("UTF-8") : apk;
            Vault.prefs(app).edit().putString("trusted", "c0").commit();
            check(radio().hearth.approved().version == here, "this version has been approved before");
            home();
            click(R.string.more);
            click(R.string.guard);
            until("written and not published: it says so", () -> find(root(), app.getString(R.string.guard_soon), 1) != null && find(root(), "change number 2", 1) != null);
            check(find(app.getString(R.string.guard_github)) != null && find(root(), app.getString(R.string.guard_ask), 1) == null, "and where to go, instead of nothing to tap");
            click(R.string.guard_close);
            latest[0] = here + 1;
            click(R.string.more);
            click(R.string.guard);
            until("published: there is a button to try it", () -> find(app.getString(R.string.guard_try)) != null);
            check(find(root(), "change number 1", 1) != null && find(root(), app.getString(R.string.guard_soon), 1) != null, "with what is in it, and what is still to come");
            click(R.string.guard_try);
            until("and it goes on to the installing", () -> find(app.getString(R.string.guard_close)) == null);
            Thread.sleep(3000);
            say("   after the button: " + words(root(), new StringBuilder()));
            if (find(app.getString(android.R.string.cancel)) != null) click(android.R.string.cancel);
            Vault.prefs(app).edit().remove("resume").commit(); // Android may have asked whether we may install
            open();
            Vault.prefs(app).edit().putString("trusted", "c2").commit();
            latest[0] = here;
        });
        test("late", () -> {
            Item trip = ben.h.outings.go("la sierra", System.currentTimeMillis() + 60_000, Hearth.nobody());
            until("we know that Ben is out", () -> mine(trip.id) != null);
            away();
            java.lang.reflect.Field f = Outings.class.getDeclaredField("routes");
            f.setAccessible(true);
            radio().hearth.outings.walk(mine(trip.id));
            synchronized (radio().hearth) {
                ((Route) ((java.util.Map<?, ?>) f.get(radio().hearth.outings)).get(trip.id)).due = System.currentTimeMillis() - Route.GRACE - 1000; // as if it were later
            }
            open();
            until("our own phone worries", () -> late().contains(app.getString(R.string.late, "Ben")));
            away();
            ben.h.outings.back(ben.h.outings.outing(), trip.due, true);
            until("we hear Ben is back", () -> notified(12).contains(app.getString(R.string.is_back, "Ben")));
            radio().news(radio().here, Hearth.APPROVED, radio().hearth.tribe.get(ben.h.me));
            until("an update leaves the return notice in place", () -> !notified(5).isEmpty() && notified(12).contains(app.getString(R.string.is_back, "Ben")));
            until("until he is back", () -> late().isEmpty() && mine(trip.id) != null && radio().hearth.outings.walk(mine(trip.id)).over);
            open();
        });
        test("delete-everywhere", () -> {
            chat();
            click(R.string.plus);
            click(R.string.search);
            type(R.string.search, "CENAMOS");
            until("only what was looked for", () -> find("¿cenamos?") != null && find("hola mamá") == null);
            back();
            home();
            chat();
            type(R.string.write, "withdraw this");
            click(R.string.send);
            until("Ben has the text", () -> ben.texts().contains("withdraw this"));
            longClick("withdraw this");
            click(R.string.delete);
            sees(R.string.delete_sure);
            click(R.string.delete);
            sees(R.string.message_deleted);
            until("Ben sees a marker", () -> !ben.texts().contains("withdraw this") && ben.latest(Item.DELETED) != null);
        });
        test("leave-in-a-place", () -> {
            chat();
            type(R.string.write, "the spring is dry");
            click(R.string.send);
            until("Ben has it", () -> ben.texts().contains("the spring is dry"));
            Item mine = radio().hearth.circle(0, "the spring is dry").get(0);
            Item his = ben.h.story.get(mine.id);
            longClick("the spring is dry");
            click(R.string.pin_on);
            sees(R.string.pin_help);
            click(R.string.pin_put);
            sees(R.string.pin_help); // no place yet: it stays here
            runOnMainSync(() -> ((MapView) viewOf(R.string.pin_map)).tap.at(40_850_000, -3_950_000));
            click(app.getString(R.string.pin_metres, 100));
            shot("place");
            click(R.string.pin_put);
            until("Ben knows where", () -> ben.h.pins.of(his) != null && ben.h.pins.of(his).near == 100 && ben.h.pins.of(his).lat == 40_850_000);
            click(app.getString(R.string.pin_waits, 100));
            sees(R.string.pin_talk);
            back();
            longClick("the spring is dry");
            click(R.string.pin_off);
            until("nor does it wait there any more", () -> ben.h.pins.of(his) == null);
            until("and it says so", () -> find(app.getString(R.string.pin_waits, 100)) == null);
            android.graphics.Bitmap sky = android.graphics.Bitmap.createBitmap(320, 240, android.graphics.Bitmap.Config.ARGB_8888);
            sky.eraseColor(0xFF3377CC);
            java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
            sky.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, jpeg);
            Item photo = ben.h.share(Item.PHOTO, new ByteArrayInputStream(jpeg.toByteArray()), jpeg.size(), 320, 240, Hearth.nobody());
            check(ben.h.pins.put(photo, new int[]{40_850_000, -3_950_000}, 50), "a photo waits too");
            until("we have it, and where", () -> radio().hearth.story.get(photo.id) != null && radio().hearth.story.get(photo.id).whole && radio().hearth.pins.of(radio().hearth.story.get(photo.id)) != null);
            runOnMainSync(() -> ((MainActivity) screen).pins.open(radio().hearth.story.get(photo.id)));
            until("and there it is, with its place", () -> viewOf(R.string.photo) != null && viewOf(R.string.pin_map) != null);
            shot("place-photo");
            back();
            ben.h.delete(photo);
        });
        test("gallery", () -> {
            File file = new File(dir("gallery"), "marked.jpg");
            Bitmap b = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888);
            b.eraseColor(0xFF22AA55);
            Files.write(file.toPath(), Pictures.jpeg(b));
            android.media.ExifInterface where = new android.media.ExifInterface(file.getPath());
            where.setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE, "40/1,25/1,0/1");
            where.setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE_REF, "N");
            where.setAttribute(android.media.ExifInterface.TAG_GPS_LONGITUDE, "3/1,42/1,0/1");
            where.setAttribute(android.media.ExifInterface.TAG_GPS_LONGITUDE_REF, "W");
            boolean marks = Build.VERSION.SDK_INT >= 28; // Android 8 cannot write the place into our picture
            if (marks) where.saveAttributes();
            check(!marks || where.getLatLong(new float[2]), "the original says where it was taken");
            home();
            pick(luna);
            sees(app.getString(R.string.only_for, "Luna"));
            Instrumentation.ActivityMonitor again = addMonitor(MainActivity.class.getName(), null, false);
            Activity old = screen;
            runOnMainSync(old::recreate); // what Android does when memory is short and the gallery is in front
            until("the screen is made anew", () -> again.getLastActivity() != null && again.getLastActivity() != old && Radio.screen);
            screen = again.getLastActivity();
            removeMonitor(again);
            Item before = luna.latest(Item.PHOTO);
            Item bens = ben.latest(Item.PHOTO);
            runOnMainSync(() -> ((MainActivity) screen).onActivityResult(1, Activity.RESULT_CANCELED, null));
            runOnMainSync(() -> ((MainActivity) screen).onActivityResult(1, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(file))));
            sees(app.getString(R.string.only_for, "Luna"));
            click(R.string.discard);
            Thread.sleep(2000);
            check(luna.latest(Item.PHOTO) == before, "nothing goes when it is cancelled or discarded");
            runOnMainSync(() -> ((MainActivity) screen).onActivityResult(1, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(file))));
            sees(app.getString(R.string.only_for, "Luna"));
            click(R.string.send);
            until("Luna has it", () -> luna.latest(Item.PHOTO) != before && luna.latest(Item.PHOTO).whole);
            byte[] got = bytes(luna, luna.latest(Item.PHOTO));
            Bitmap shown = BitmapFactory.decodeByteArray(got, 0, got.length);
            check(shown.getWidth() == 800 && Math.abs((shown.getPixel(400, 300) >> 8 & 255) - 0xAA) < 12, "the picture that was chosen");
            check(!new android.media.ExifInterface(new ByteArrayInputStream(got)).getLatLong(new float[2]), "and it no longer says where");
            Thread.sleep(2000);
            check(ben.latest(Item.PHOTO) == bens, "Ben gets nothing");
        });
        test("quiet-rest", () -> {
            home();
            if (!radio().listening) click(R.string.listen);
            until("listening", () -> radio().listening && radio().speaking == null);
            java.lang.reflect.Field f = Radio.class.getDeclaredField("active");
            f.setAccessible(true);
            f.setLong(radio(), SystemClock.elapsedRealtime() - 9 * 60_000);
            say(luna, 10);
            until("after nine minutes it still plays", () -> radio().speaking != null);
            until("to the end", () -> radio().speaking == null);
            f.setLong(radio(), SystemClock.elapsedRealtime() - 11 * 60_000);
            away();
            say(ben, 10);
            until("after eleven it only rings", () -> notified(3).contains("Ben"));
            check(!radio().listening && radio().speaking == null, "in silence");
            open();
        });
        test("asks-after-closing", () -> {
            home();
            shell("dumpsys deviceidle whitelist -app.lumbre");
            away();
            radio().notices.shut(true); // as when Android has not let it begin again
            until("it says that nothing arrives", () -> notified(15).contains(app.getString(R.string.shut_title)));
            open();
            home(); // answers "later" to whatever is asked
            check(!Vault.prefs(app).getBoolean("shut", false), "it has asked at once, and only once");
            radio().notices.shut(true);
            runOnMainSync(() -> ((MainActivity) screen).getMore().arrive());
            until("about the screen off", () -> find(root(), app.getString(R.string.battery_help), 1) != null);
            until("later", () -> { answer(""); return find(root(), app.getString(R.string.battery_help), 1) == null; });
            runOnMainSync(() -> ((MainActivity) screen).getMore().arrive());
            Thread.sleep(1500);
            check(find(root(), app.getString(R.string.battery_help), 1) == null, "and not again for a week");
            runOnMainSync(() -> radio().notices.shut(false));
            until("and the notice goes once it listens", () -> notified(15).isEmpty());
        });
        test("last-heard", () -> {
            home();
            if (radio().hearth.version(ben.h.me) == 0) {
                click(R.string.more);
                click(R.string.family);
                sees(R.string.version_unknown); // his does not say it
                ben.h.version = 84;
                radio().hearth.hello();
                until("Ben's version is known", 90, () -> radio().hearth.version(ben.h.me) == 84);
                back();
                click(R.string.more);
                click(R.string.family);
                sees(app.getString(R.string.version_of, 84));
                back();
            }
            pick(luna);
            sees(app.getString(R.string.heard, ""));
            check(System.currentTimeMillis() - radio().hearth.tribe.get(luna.h.me).heard < 60_000, "a moment ago");
        });
        test("rename", () -> {
            home();
            click(R.string.more);
            click(R.string.rename);
            type(R.string.your_name, "Mamá");
            click("Frog");
            click(android.R.string.ok);
            until("the others see the new name and animal", () -> luna.h.tribe.get(radio().hearth.me).name.equals("Mamá") && luna.h.tribe.get(radio().hearth.me).animal == 5);
            check(Vault.prefs(app).getInt("animal", 0) == 5 && Vault.prefs(app).getString("name", "").equals("Mamá"), "and this phone remembers them");
        });
        test("second-admin", () -> {
            Hearth h = radio().hearth;
            click(R.string.more);
            click(R.string.family);
            click("Ben");
            click(R.string.admin_on);
            until("Ben can invite", () -> ben.h.admin());
            click(R.string.more);
            click(R.string.family);
            click("Ben");
            click(R.string.admin_off);
            until("and then no longer", () -> !ben.h.admin() && h.others().size() == 2);
        });
        test("check-connection", () -> {
            click(R.string.more);
            click(R.string.family);
            click("Luna");
            click(R.string.check);
            String code = luna.h.peers.code(radio().hearth.peers.me);
            until("all thirty digits", () -> words(root(), new StringBuilder()).replaceAll("\\s+", " ").contains(code.replaceAll("\\s+", " ")));
            click(android.R.string.ok);
        });
    }

    /** The ways to reach each other, new and lost phones, and several tribes. */
    private void roads() throws Exception {
        test("server-move", () -> {
            home();
            click(R.string.more);
            click(R.string.family);
            click(R.string.move);
            type("host:port", "127.0.0.1:1");
            click(android.R.string.ok);
            sees(R.string.move_bad);
            click(android.R.string.ok);
            check(radio().hearth.server().number == 0 && radio().linked, "a server that does not answer changes nothing");
            click(R.string.more);
            click(R.string.family);
            click(R.string.move);
            type("host:port", "localhost:1883");
            click(android.R.string.ok);
            sees(R.string.move_ok);
            click(android.R.string.ok);
            until("Luna hears of it by herself", () -> luna.h.server().now.equals("localhost:1883") && luna.h.server().number == 1);
            chat();
            type(R.string.write, "en la mudanza");
            click(R.string.send);
            until("words go on", () -> luna.texts().contains("en la mudanza") && ben.texts().contains("en la mudanza"));
            until("and the old place is left when all have moved", 150, () -> radio().hearth.server().done && radio().hearth.server().places().size() == 1);
            Thread.sleep(3000);
            luna.h.write("ya estamos", Hearth.nobody());
            sees("ya estamos");
        });
        test("wifi-only", () -> {
            java.lang.reflect.Field lan = Nearby.class.getDeclaredField("lan");
            lan.setAccessible(true);
            ((Lan) lan.get(radio().nearby)).close();
            lan.set(radio().nearby, null); // as when this phone becomes a hotspot, and Android says nothing
            until("Lumbre notices by itself that there is a Wi-Fi", 30, () -> radio().nearby.wifi());
            luna.nearby();
            broker.close();
            until("the relay is gone", () -> !radio().linked);
            try {
                chat();
                type(R.string.write, "por el wifi");
                click(R.string.send);
                until("it goes over the Wi-Fi", () -> luna.texts().contains("por el wifi"));
                until("and the fire knows that Luna is on it", () -> (radio().nearby.roads(luna.h.peers.me) & Roads.WIFI) != 0);
                luna.h.write("te oigo", Hearth.nobody());
                sees("te oigo");
            } finally {
                broker = new Broker();
            }
            until("and Ben gets it once the relay is back", 150, () -> ben.texts().contains("por el wifi") && ben.texts().contains("te oigo"));
        });
        test("no-coverage", () -> {
            luna.lan.close();
            luna.lan = null;
            network("disable");
            try {
                until("Android says there is no network", 60, () -> !radio().linked);
                Thread.sleep(3000);
                apart(); // what Ben said may have come through Luna and her Wi-Fi: then he would seem to be here too, and nothing be asked
                boolean able = Build.VERSION.SDK_INT >= 29;
                if (able) { // it asks once by itself
                    sees(R.string.no_cover);
                    click(R.string.reach_no);
                }
                int calls = broker.calls;
                chat();
                type(R.string.write, "sin cobertura");
                click(R.string.send);
                if (able) { // and once more when it matters
                    sees(R.string.no_cover);
                    click(R.string.reach_always);
                    until("Lumbre looks by itself", () -> radio().nearby.mode() == Reach.AUTO && (radio().nearby.blueOn() || radio().nearby.blocked()));
                    Thread.sleep(3000);
                    open(); // Android may be asking about Bluetooth
                    chat();
                }
                sees(app.getString(R.string.waiting, ""));
                Thread.sleep(15_000);
                check(broker.calls == calls, "it does not even try");
                check(find(app.getString(R.string.no_cover)) == null, "and no more questions");
            } finally {
                network("enable"); // or everything after this would fail too
            }
            until("it goes by itself when there is coverage", 120, () -> luna.texts().contains("sin cobertura"));
        });
        test("bluetooth-choice", () -> {
            open(); // whatever Android was asking about Bluetooth
            home();
            String[] ways = app.getResources().getStringArray(R.array.reach);
            click(R.string.more);
            click(R.string.reach);
            click(ways[Reach.ALWAYS]);
            if (Build.VERSION.SDK_INT < 29) {
                check(radio().nearby.mode() == Reach.ASK, "older phones say that they cannot");
                return;
            }
            until("it is on", () -> radio().nearby.mode() == Reach.ALWAYS);
            Thread.sleep(4000);
            open();
            home();
            click(R.string.more);
            click(R.string.reach);
            click(ways[Reach.NEVER]);
            until("it is off", () -> radio().nearby.mode() == Reach.NEVER && !radio().nearby.blueOn());
        });
        test("direct-wifi", () -> {
            boolean able = Build.VERSION.SDK_INT >= 29 && app.getPackageManager().hasSystemFeature("android.hardware.wifi.direct");
            String[] ways = app.getResources().getStringArray(R.array.reach);
            home();
            int before = radio().nearby.mode();
            click(R.string.more);
            click(R.string.reach);
            click(ways[Reach.DIRECT]);
            if (!able) {
                check(radio().nearby.mode() == before, "a phone that cannot stays as it was");
                return;
            }
            until("it is chosen", () -> radio().nearby.mode() == Reach.DIRECT);
            until("it looks for the others", () -> app.getString(R.string.direct_looking).equals(direct()));
            check(!radio().nearby.blueOn(), "without Bluetooth");
            Thread.sleep(25_000); // more than one turn: it opens the network, and looks for that of others
            check(app.getString(R.string.direct_looking).equals(direct()), "and goes on: " + direct());
            shell("svc wifi disable");
            try {
                until("it says that the Wi-Fi is off", 30, () -> app.getString(R.string.direct_off).equals(direct()));
            } finally {
                shell("svc wifi enable");
            }
            until("and goes on by itself when it is on again", 60, () -> app.getString(R.string.direct_looking).equals(direct()));
            open(); // Android may be showing something
            home();
            click(R.string.more);
            click(R.string.reach);
            click(ways[Reach.NEVER]);
            until("it is off", () -> direct() == null);
        });
        test("orders-from-other-apps", () -> {
            home();
            if (radio().listening) click(R.string.rest);
            until("at rest", () -> !radio().listening);
            shell("am start -n app.lumbre/.MainActivity -a listen");
            shell("am start -n app.lumbre/.MainActivity -a review");
            shell("am start -n app.lumbre/.MainActivity --es pass x -a listen");
            app.startActivity(new Intent(app, MainActivity.class).setAction("notes zzz").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Thread.sleep(3000);
            check(!radio().listening, "nobody else can open our ears");
        });
        test("rubbish", () -> {
            Keys k = luna.h.ring().get(0);
            for (int n = 0; n < 3000; n++) {
                Packet p = new Packet();
                p.type = n % 10;
                p.time = System.currentTimeMillis();
                p.member = n % 2 == 0 ? luna.h.peers.me : Keys.RANDOM.nextLong();
                p.audio = Keys.random(p.type == Packet.PIECE ? Packet.BIG : Packet.CHUNK);
                p.voice = Keys.random(16);
                p.n = Keys.RANDOM.nextInt();
                luna.relay.send(k.topic(Keys.today()), n % 3 == 0 ? Keys.random(n % 1000) : k.seal(p, Keys.random(16), 0));
            }
            luna.h.write("¿sigues ahí?", Hearth.nobody());
            until("it is still there", 90, () -> mine("¿sigues ahí?"));
        });
        test("not-confirmed", () -> {
            chat();
            ben.h.write("lo digo yo", Hearth.nobody());
            sees("lo digo yo");
            Item his = mine(ben.h.circle(0, "lo digo yo").get(0).id);
            check(find(app.getString(R.string.unsure)) == null, "what came from its author needs no mark");
            his.unsure = true; // as if somebody else had handed it back
            runOnMainSync(() -> radio().changed());
            until("the conversation says so", () -> words(root(), new StringBuilder()).contains(app.getString(R.string.unsure)));
            his.unsure = false;
            runOnMainSync(() -> radio().changed());
            until("until the author confirms it", () -> !words(root(), new StringBuilder()).contains(app.getString(R.string.unsure)));
        });
        test("new-phone", () -> {
            int number = luna.h.me;
            Pal old = luna;
            radio().hearth.write("para volver a leer", Hearth.nobody());
            radio().hearth.write("y esto entre nosotras", Collections.singleton(number));
            until("she has something to lose", () -> old.texts().contains("para volver a leer") && old.texts().contains("y esto entre nosotras"));
            Thread.sleep(5000);
            luna = new Pal(dir("luna2"), "x", AT, invitation(old));
            sees(app.getString(R.string.knock_back, "Luna"));
            sees(app.getString(R.string.knock_far, "Luna"));
            check(find(app.getString(R.string.let_in)) == null, "she is far away, and nobody comes in from there");
            luna.nearby();
            click(R.string.let_in);
            until("she is Luna again", 90, () -> luna.h.me == number && luna.h.name.equals("Luna"));
            until("her conversations come back", 90, () -> luna.texts().contains("para volver a leer") && luna.texts().contains("y esto entre nosotras"));
            until("and we confirm our own words", 90, () -> luna.h.circle(0, "para volver a leer").stream().noneMatch(i -> i.unsure));
            until("the old phone falls silent", 90, () -> old.h.closed);
            old.close();
            luna.leaves();
            apart();
        });
        test("remove", () -> {
            Keys before = radio().hearth.ring().get(0);
            click(R.string.more);
            click(R.string.family);
            click("Ben");
            click(R.string.expel);
            click(R.string.expel);
            until("Ben is out", 90, () -> ben.h.closed && radio().hearth.others().size() == 1);
            Keys after = radio().hearth.ring().get(0);
            check(!after.same(before), "the family has another key");
            until("Luna has it", 90, () -> luna.h.ring().get(0).topic(Keys.today()).equals(after.topic(Keys.today())));
            chat();
            type(R.string.write, "sin Ben");
            click(R.string.send);
            until("the family goes on", () -> luna.texts().contains("sin Ben"));
            Thread.sleep(3000);
            check(!ben.texts().contains("sin Ben"), "without him");
        });
        test("several-tribes", () -> {
            Pal leo = new Pal(dir("leo"), "Leo", AT, null);
            leo.nearby();
            home();
            check(find("Casa") == null, "with one tribe there is nothing to see");
            click(R.string.more);
            click(R.string.add_tribe);
            sees(R.string.join);
            sees(R.string.light);
            back();
            Keys qr = Keys.fromBytes(leo.h.invite(0).toBytes());
            runOnMainSync(() -> ((MainActivity) screen).joins.scanned(qr));
            sees(R.string.add_help);
            type(R.string.tribe_name, "Fútbol");
            type(R.string.tribe_first, "Casa");
            click(R.string.enter);
            until("both are here", 90, () -> radio().camps.size() == 2 && radio().hearth.me != 0 && leo.h.others().size() == 1);
            check(radio().here.name().equals("Fútbol"), "and the new one is on the screen");
            check(leo.h.others().get(0).name.equals(radio().hearth.name), "under our name");
            answer(""); // whether Lumbre may go on while the phone sleeps
            check(radio().camps.get(0).hearth.others().size() > 0, "the first is as it was");
            leo.h.write("gol", Hearth.nobody());
            until("words come in", () -> mine("gol"));
            radio().hearth.write("vamos", Hearth.nobody());
            until("and go out", () -> leo.texts().contains("vamos"));
            check(!luna.texts().contains("vamos") && !luna.texts().contains("gol"), "and nothing of it reaches the family");
            home();
            sees(app.getString(R.string.hold_tribe, "Fútbol"));
            check(!radio().listening || !radio().here.audible(), "a new tribe begins at rest");
            click(R.string.listen);
            sees(app.getString(R.string.hear_only, "Fútbol"));
            until("Leo sees the ear", () -> leo.h.others().get(0).ears);
            clickStart("Casa");
            until("we are at home", () -> radio().here.id == 0);
            sees(app.getString(R.string.hold_tribe, "Casa"));
            sees(app.getString(R.string.hear_only, "Casa"));
            until("and Leo sees that we do not hear him", () -> !leo.h.others().get(0).ears);
            leo.h.write("otro gol", Hearth.nobody());
            sees("Fútbol. " + app.getString(R.string.unread_badge, 2));
            Item voice = leo.h.speak(Hearth.nobody());
            leo.h.piece(voice, 0, new byte[Packet.CHUNK], Keys.random(16));
            until("somebody speaks there", () -> radio().air() != null && radio().air().camp == radio().camps.get(1));
            check(radio().speaking == null, "but we only hear the one where we are");
            leo.h.over(voice, 1, Keys.random(16));
            leo.h.write("para ti", Collections.singleton(radio().camps.get(1).hearth.me));
            sees("Leo. " + app.getString(R.string.unread_badge, 1));
            clickStart("Leo");
            sees("para ti");
            check(radio().here.name().equals("Fútbol"), "his face takes us to what he said to us alone");
            home();
            plan(radio().camps.get(0), Hearth.nobody(), "regar las plantas", 0);
            plan(radio().camps.get(0), Collections.singleton(luna.h.me), "regalo de Ben", 0);
            plan(radio().camps.get(1), Hearth.nobody(), "lavar las camisetas", 0);
            plan(radio().camps.get(1), Collections.singleton(leo.h.me), "devolver el balon", 0);
            plan(radio().camps.get(0), Hearth.nobody(), "comida", 2);
            plan(radio().camps.get(1), Hearth.nobody(), "comida", 2);
            plan(radio().camps.get(1), Collections.singleton(leo.h.me), "cine", 1);
            int before = forUs(); // counted over both tribes, and each of them knows us by another number
            Camp home = radio().camps.get(0), football = radio().camps.get(1);
            check(radio().here == football, "the task is in the tribe that is not on the screen");
            Task ours = home.hearth.tasks.add(Hearth.nobody());
            home.hearth.tasks.write(ours, Task.TEXT, Tasks.text("sacar la basura"));
            home.hearth.tasks.write(ours, Task.WHO, Task.number(football.hearth.me));
            Thread.sleep(2000);
            check(forUs() == before, "our number of one tribe means nothing in the other");
            home.hearth.tasks.write(ours, Task.WHO, Task.number(home.hearth.me));
            until("one more for us", () -> forUs() == before + 1);
            home.hearth.tasks.write(ours, Task.DONE, Task.flag(true));
            until("and done", () -> forUs() == before);
            home.hearth.tasks.write(ours, Task.DROP, Task.flag(true));
            clickStart(app.getString(R.string.plans));
            click(R.string.tasks);
            sees("regar las plantas");
            shot("two-tribes-tasks");
            below("devolver el balon");
            sees(R.string.whom_for); // with several tribes one has to say it
            click(R.string.calendar);
            until("what stands in both is there once, with both names", () -> find(root(), "cine", 0) != null || scroll(root()) && false);
            shot("two-tribes-calendar");
            click("Fútbol");
            click(R.string.tasks);
            sees("lavar las camisetas");
            sees("devolver el balon"); // also what is only between Leo and us
            check(find(root(), "regar las plantas", 0) == null, "and nothing of the other tribe");
            shot("one-tribe-tasks");
            shut();
            click(R.string.more);
            click(R.string.this_tribe);
            clickStart(app.getString(R.string.ears_when));
            click(R.string.ears_always);
            clickStart("Casa");
            sees(app.getString(R.string.hear_many, "Casa, Fútbol"));
            runOnMainSync(() -> radio().listen(false));
            click(R.string.tribe_map);
            sees(R.string.talk_count);
            clickStart("Casa");
            until("from the map into one", () -> radio().here.id == 0 && find(root(), app.getString(R.string.hold_tribe, "Casa"), 0) != null);
            click(R.string.tribe_map);
            click(R.string.talk_count);
            click(R.string.talk_begin); // these phones have no lock
            until("it counts from today", () -> find(root(), app.getString(R.string.talk_since, java.text.DateFormat.getDateInstance().format(new java.util.Date())), 0) != null);
            runOnMainSync(() -> ((MainActivity) screen).sent());
            check(Vault.prefs(app).getInt("talk.0", 0) == 1, "once here");
            clickStart(app.getString(R.string.talk_since, "").trim());
            click(R.string.talk_erase);
            sees(R.string.talk_count);
            check(Vault.prefs(app).getAll().keySet().stream().noneMatch(x -> x.startsWith("talk.")), "and nothing of it stays");
            back();
            sees(app.getString(R.string.hold_tribe, "Casa")); // a slow phone needs a moment
            Keys again = Keys.fromBytes(leo.h.invite(0).toBytes());
            runOnMainSync(() -> ((MainActivity) screen).joins.scanned(again));
            sees(R.string.same_tribe);
            click(android.R.string.ok);
            home();
            File file = new File(dir("tribes"), "casa.jpg");
            Bitmap large = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888);
            large.eraseColor(0xFF8855CC);
            Files.write(file.toPath(), Pictures.jpeg(large));
            runOnMainSync(() -> ((MainActivity) screen).onActivityResult(1, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(file))));
            sees(app.getString(R.string.only_for, app.getString(R.string.everybody)));
            Item hers = luna.latest(Item.PHOTO);
            runOnMainSync(() -> { // on to the other tribe while the photo is still being made small
                java.util.ArrayList<View> send = new java.util.ArrayList<>();
                screen.getWindow().getDecorView().findViewsWithText(send, app.getString(R.string.send), View.FIND_VIEWS_WITH_TEXT);
                send.get(0).performClick();
                radio().go(radio().camps.get(1));
            });
            until("the photo goes where it was shown for", () -> luna.latest(Item.PHOTO) != hers);
            Thread.sleep(2000);
            check(leo.latest(Item.PHOTO) == null && radio().camps.get(1).hearth.circle(0, "").stream().noneMatch(i -> i.kind == Item.PHOTO), "and the other tribe has nothing of it");
            runOnMainSync(() -> radio().go(radio().camps.get(0)));
            home();
            click(R.string.more);
            click(R.string.stop);
            until("off", () -> radio() == null);
            open();
            until("both are there after a restart", () -> radio() != null && radio().camps.size() == 2 && radio().linked);
            clickStart("Fútbol");
            until("in the second", () -> radio().here.id != 0);
            check(mine("otro gol"), "with its words");
            click(R.string.more);
            click(R.string.this_tribe);
            click(R.string.leave);
            click(R.string.leave);
            until("one is left", () -> radio().camps.size() == 1 && radio().here.id == 0);
            check(new File(app.getFilesDir(), "hearth.1").list().length == 0 && radio().hearth.others().size() > 0, "one is forgotten, and the other stays");
            sees(R.string.hold);
            leo.close();
        });
        test("direct-expelled", () -> {
            if (Build.VERSION.SDK_INT < 29 || !app.getPackageManager().hasSystemFeature("android.hardware.wifi.direct")) return;
            Pal leo = new Pal(dir("leo2"), "Leo", AT, null);
            leo.nearby();
            home();
            click(R.string.more);
            click(R.string.add_tribe);
            sees(R.string.join);
            back();
            Keys qr = Keys.fromBytes(leo.h.invite(0).toBytes());
            runOnMainSync(() -> ((MainActivity) screen).joins.scanned(qr));
            sees(R.string.add_help);
            type(R.string.tribe_name, "Remo");
            click(R.string.enter);
            until("both are here", 90, () -> radio().camps.size() == 2 && radio().hearth.me != 0 && leo.h.others().size() == 1);
            int before = radio().nearby.mode();
            try {
                Vault.prefs(app).edit().putInt("reach", Reach.DIRECT).commit();
                runOnMainSync(() -> radio().nearby.chosen());
                until("there is a direct Wi-Fi in this tribe", () -> network() != null);
                String theirs = network();
                away();
                leo.h.expel(radio().hearth.me);
                until("we are out", 90, () -> radio().hearth.closed);
                until("and off their Wi-Fi", () -> network() == null);
                runOnMainSync(() -> radio().nearby.beat(false));
                Thread.sleep(1000);
                check(network() == null, "a pulse does not bring it back");
                runOnMainSync(() -> radio().go(radio().camps.get(0)));
                until("the other tribe has its own", () -> network() != null && !network().equals(theirs));
                runOnMainSync(() -> radio().go(radio().camps.get(1)));
                until("and here there is none", () -> network() == null);
                runOnMainSync(() -> radio().stop());
                until("off", () -> radio() == null);
                open();
                until("both are there after a restart", () -> radio() != null && radio().camps.size() == 2);
                Thread.sleep(3000);
                check(radio().hearth.closed && network() == null, "nor does a restart");
            } finally {
                Vault.prefs(app).edit().putInt("reach", before).commit();
                runOnMainSync(() -> { if (radio() != null) radio().nearby.chosen(); });
            }
            click(R.string.leave);
            until("one is left", () -> radio().camps.size() == 1 && radio().here.id == 0);
            sees(R.string.hold);
            leo.close();
        });
        test("trip", () -> {
            home();
            click(R.string.more);
            click(R.string.add_tribe);
            click(R.string.light_passing);
            type(R.string.tribe_name, "Viaje");
            click(R.string.own_relay);
            type("host:port", AT);
            click(android.R.string.ok);
            click(R.string.enter);
            until("a tribe for a trip", () -> radio().camps.size() == 2 && radio().hearth.passing && radio().hearth.admin());
            Pal far = new Pal(dir("far"), "Mia", AT, invitation(null));
            sees(app.getString(R.string.knock, "Mia"));
            click(R.string.let_in);
            until("she comes in from afar", 90, () -> far.h.me != 0 && far.h.passing);
            check(!radio().camps.get(0).hearth.passing, "the family stays closed");
            home();
            click(R.string.more);
            click(R.string.this_tribe);
            click(R.string.leave);
            click(R.string.leave);
            until("over", () -> radio().camps.size() == 1);
            far.close();
        });
    }

    // ---------------------------------------------------------------- the same phone, after an update

    private void off() throws Exception {
        open();
        home();
        click(R.string.more);
        click(R.string.stop);
        until("it is off", () -> radio() == null);
    }

    /** GitHub has a version after this one: a real file, built by upgrade.sh. */
    private void newer() throws Exception {
        byte[] apk;
        try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("cat /data/local/tmp/next.apk"))) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            apk = out.toByteArray();
        }
        check(apk.length > 100_000, "there is a next version");
        String change = "{\"sha\":\"next\",\"author\":{\"login\":\"claude\"},\"commit\":{\"author\":{\"name\":\"x\"},\"message\":\"something new\",\"verification\":{\"verified\":true}}}";
        Update.web = url -> url.contains("/commits") ? ("[" + change + "]").getBytes("UTF-8")
                : url.contains("/releases?") ? "[{\"tag_name\":\"v1.2\",\"target_commitish\":\"next\"}]".getBytes("UTF-8") : apk;
        Vault.prefs(app).edit().putLong("asked.sleep", System.currentTimeMillis()).commit();
    }

    /** In Android's own windows: whatever says one of these, or what it is in. */
    private boolean tap(String... words) {
        for (String w : words) for (AccessibilityNodeInfo n = find(root(), w, 0); n != null; n = n.getParent()) if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }

    private boolean ours() {
        return root() != null && "app.lumbre".contentEquals(root().getPackageName());
    }

    /** The first time Android has to allow it. From version 11 on, it closes Lumbre at that moment: nothing after it is sure to run. */
    private void allow() throws Exception {
        test("install-allow", () -> {
            newer();
            Vault.prefs(app).edit().putString("trusted", "before").commit();
            open();
            until("it is in the family", () -> radio() != null && radio().hearth.me != 0);
            check(!app.getPackageManager().canRequestPackageInstalls(), "not allowed yet");
            home();
            click(R.string.more);
            click(R.string.guard);
            until("there is a next version", () -> find(app.getString(R.string.guard_ours)) != null || find(app.getString(R.string.guard_try)) != null);
            if (find(app.getString(R.string.guard_ours)) != null) click(R.string.guard_ours); // the list does not reach back to what we trusted
            click(R.string.guard_try);
            until("Android's settings", 30, () -> root() != null && !ours());
            say("   settings: " + words(root(), new StringBuilder()));
            until("allowed", 30, () -> tap("Allow from this source") || app.getPackageManager().canRequestPackageInstalls());
            Thread.sleep(3000);
        });
    }

    /** It goes on where it was. No the first time, and it says so; yes the second, and Android closes us. */
    private void install() throws Exception {
        test("install-goes-on", () -> {
            newer();
            open();
            until("by itself, to the code", 60, () -> find(app.getString(R.string.guard_code)) != null);
            click(R.string.guard_try);
            until("Android asks", 60, () -> root() != null && !ours());
            say("   Android: " + words(root(), new StringBuilder()));
            until("no", 20, () -> tap("Cancel"));
            until("it says that nothing was installed", 30, () -> find(app.getString(R.string.up_not, 2)) != null);
            click(R.string.up_again);
            until("the code again", 60, () -> find(app.getString(R.string.guard_code)) != null);
            click(R.string.guard_try);
            until("Android asks again", 60, () -> root() != null && !ours());
            say("   yes: the rest is seen from outside");
            until("yes", 20, () -> tap("Update", "Install"));
            Thread.sleep(30_000);
        });
    }

    private void installed() throws Exception {
        test("install-done", () -> {
            check(Vault.version(app) == 2, "the new version runs");
            newer();
            open();
            until("it offers to send it to the tribe", 60, () -> find(app.getString(R.string.guard_approve)) != null);
            click(R.string.guard_close);
        });
    }

    private void again() throws Exception {
        test("survives-update", () -> {
            open();
            until("it is in the family", () -> radio() != null && radio().hearth.me != 0 && radio().linked);
            chat();
            sees("sin Ben");
            check(radio().hearth.admin() && radio().hearth.others().size() == 1 && mine("hola familia"), "with everything it had");
        });
        test("sealed-files", () -> {
            int files = 0;
            for (File f : everything(app.getDataDir())) {
                String raw = new String(Files.readAllBytes(f.toPath()), "UTF-8");
                files++;
                for (String secret : new String[]{"hola familia", "sin Ben", "solo para ti"}) check(!raw.contains(secret), f + " can be read");
            }
            check(files > 5, "there were files to look at");
        });
        test("switch-off", () -> {
            home();
            click(R.string.more);
            click(R.string.stop);
            until("it is off", () -> radio() == null);
            check(Vault.prefs(app).getBoolean("off", false), "and stays off after a restart of the phone");
            open();
            until("opening it lights the fire again", () -> radio() != null && radio().linked);
        });
        test("leave", () -> {
            home();
            Effort mine = new Effort(System.currentTimeMillis() - 3_600_000); // one of ours, which is not of the tribe
            mine.began = 1000;
            for (int n = 0; n <= 100; n++) mine.add(1000 + n * 2000, 40_850_000 + n * 50, -3_950_000, 4);
            mine.finish(201_000);
            Tracker.efforts(app).save(mine);
            click(R.string.more);
            click(R.string.leave);
            click(R.string.leave);
            sees(R.string.light);
            check(!Vault.any(app) && new File(app.getFilesDir(), "hearth").list().length == 0, "nothing stays on the phone");
            Effort kept = new Efforts(Vault.disk(app, Vault.EFFORTS)).load(mine.id); // as after a restart, with the key that Android keeps
            check(kept != null && kept.points.size() == 101 && kept.whole(), "but our own walk does");
            click(R.string.shadow);
            sees(R.string.shadow_help);
            runOnMainSync(() -> ((MainActivity) screen).shadows.one(mine.id));
            until("it can be seen without any tribe", () -> viewOf(R.string.shadow_shape) != null);
            click(R.string.shadow_delete);
            sees(R.string.shadow_delete_sure);
            click(R.string.shadow_delete);
            until("and deleted", () -> Tracker.efforts(app).all().isEmpty() && new File(app.getFilesDir(), "efforts").list().length == 1);
            back();
            sees(R.string.light);
        });
    }

    // ---------------------------------------------------------------- somebody else's fire

    /** Only where the camera looks at an invitation on the wall. */
    private void scan() throws Exception {
        test("scanner", () -> {
            open();
            click(R.string.join);
            ScanView[] eye = {null};
            until("it looks at pictures, or has read it already", 20, () -> (eye[0] = ((MainActivity) screen).joins.getScan()) != null && eye[0].looks > 0 || find(app.getString(R.string.who)) != null);
            until("it reads the invitation on the wall", 40, () -> {
                if (find(app.getString(R.string.who)) != null) return true;
                Bitmap b = eye[0].getBitmap(24, 32);
                StringBuilder s = new StringBuilder();
                if (b != null) for (int y = 0; y < 32; y++) {
                    for (int x = 0; x < 24; x++) s.append(" .:-=+*#%@".charAt((b.getPixel(x, y) >> 8 & 255) * 9 / 255));
                    s.append("|\n");
                }
                seen = eye[0].looks + " looks at\n" + s;
                return false;
            });
            back();
            sees(R.string.light);
        });
    }

    private void join() throws Exception {
        luna = new Pal(dir("luna"), "Luna", AT, null);
        open();
        test("join", () -> {
            Keys qr = Keys.fromBytes(luna.h.invite(0).toBytes());
            runOnMainSync(() -> ((MainActivity) screen).joins.scanned(qr));
            sees(R.string.who);
            click(R.string.enter);
            check(radio() == null, "not without a name");
            type(R.string.your_name, "Eva");
            click(R.string.enter);
            until("she is in", 90, () -> radio() != null && radio().hearth.me != 0 && luna.h.others().size() == 1);
            luna.h.write("bienvenida", Hearth.nobody());
            until("and hears the family", () -> mine("bienvenida"));
            check(luna.h.others().get(0).name.equals("Eva") && !radio().hearth.admin(), "under her name");
        });
        test("is-it-really", () -> {
            ben = new Pal(dir("ben"), "Ben", AT, Keys.fromBytes(luna.h.invite(0).toBytes()));
            until("Ben is in", 90, () -> radio().hearth.others().size() == 2 && radio().hearth.peers.ready(ben.h.peers.me));
            int number = ben.h.me;
            pick(ben);
            clickStart(app.getString(R.string.messages)); // perhaps with a number behind
            type(app.getString(R.string.write_to, "Ben"), "entre tú y yo");
            click(R.string.send);
            until("Ben reads it", () -> ben.texts().contains("entre tú y yo"));
            home();
            for (int round = 0; round < 2; round++) {
                ben.close();
                ben = new Pal(dir("ben" + round), "x", AT, Keys.fromBytes(luna.h.invite(number).toBytes()));
                until("Ben is back on another phone", 90, () -> ben.h.me == number && radio().hearth.peers.ready(ben.h.peers.me));
                Thread.sleep(5000);
                check(find(app.getString(R.string.moved, "Ben")) == null && radio().hearth.doubts().size() == 1, "nothing is asked from far away");
                if (round == 0) { // from their conversation, or from the family
                    pick(ben);
                    clickStart(app.getString(R.string.messages));
                    click(app.getString(R.string.together_now), 1);
                } else {
                    click(R.string.more);
                    click(R.string.family);
                    clickStart(app.getString(R.string.maybe, "Ben"));
                    click(R.string.together);
                }
                sees(app.getString(R.string.together_them, "Ben").split("\n")[0]);
                check(find(app.getString(R.string.it_is)) == null, "nor can anybody say yes");
                ben.nearby();
                sees(app.getString(R.string.moved, "Ben"));
                if (round == 0) {
                    click(R.string.not_sure);
                    check(radio().hearth.doubts().size() == 1, "the question stays open");
                    open();
                    sees(app.getString(R.string.moved, "Ben"));
                    click(R.string.it_is_not);
                } else click(R.string.it_is);
                until("answered", () -> radio().hearth.doubts().isEmpty());
                if (round == 0) {
                    home();
                    String maybe = app.getString(R.string.maybe, "Ben");
                    until("the fire marks him", () -> words(root(), new StringBuilder()).contains(maybe));
                    radio().hearth.write("solo si eres tú", java.util.Collections.singleton(number));
                    pick(ben);
                    clickStart(app.getString(R.string.messages));
                    until("the message says why it does not go", () -> words(root(), new StringBuilder()).contains(app.getString(R.string.held)));
                    Thread.sleep(12_000);
                    check(!ben.texts().contains("solo si eres tú"), "and it does not go");
                    home();
                }
                else until("yes gives the conversation back", 90, () -> ben.texts().contains("entre tú y yo"));
                if (round == 0) check(!ben.texts().contains("entre tú y yo"), "no gives nothing back");
            }
            luna.h.expel(number);
            until("only two again", () -> radio().hearth.others().size() == 1);
            ben.close();
            apart();
        });
        test("scan-photo", () -> {
            home();
            click(R.string.more);
            click(R.string.leave);
            click(R.string.leave);
            sees(R.string.light);
            int eva = luna.h.others().get(0).id;
            boolean[][] m = Qr.draw(luna.h.invite(eva).toBytes());
            Bitmap b = Bitmap.createBitmap(3000, 4000, Bitmap.Config.ARGB_8888); // as a camera would take it: large, tilted, on a table
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            c.drawColor(0xFF6A5A48);
            c.rotate(7, 1500, 2000);
            android.graphics.Paint p = new android.graphics.Paint();
            p.setColor(0xFFF4F4F0);
            c.drawRect(700, 1200, 2300, 2800, p);
            p.setColor(0xFF202024);
            float s = 1600f / (Qr.N + 8);
            for (int y = 0; y < Qr.N; y++) for (int x = 0; x < Qr.N; x++) if (m[y][x]) c.drawRect(700 + (x + 4) * s, 1200 + (y + 4) * s, 700 + (x + 5) * s, 1200 + (y + 5) * s, p);
            File f = new File(dir("photo"), "qr.jpg"), none = new File(dir("photo"), "none.jpg");
            Files.write(f.toPath(), Pictures.jpeg(b));
            b.eraseColor(0xFF808080);
            Files.write(none.toPath(), Pictures.jpeg(b));
            runOnMainSync(() -> ((MainActivity) screen).onActivityResult(2, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(none))));
            sees(R.string.scan_none);
            click(android.R.string.ok);
            runOnMainSync(() -> ((MainActivity) screen).onActivityResult(2, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(f))));
            until("a photo of the QR brings her back", 90, () -> radio() != null && radio().hearth.me == eva);
        });
        test("used-qr", () -> {
            Keys door = null; // every door in her ring has been used by now
            for (Keys k : luna.h.ring()) if (k.epoch == 0) door = k;
            Pal thief = new Pal(dir("thief"), "Ladrón", AT, Keys.fromBytes(door.toBytes()));
            Thread.sleep(20_000);
            check(thief.h.me == 0 && luna.h.others().size() == 1, "the QR works once");
            thief.close();
        });
        test("removed", () -> {
            int eva = radio().hearth.me;
            luna.h.expel(eva);
            sees(R.string.expelled);
            click(R.string.over_clear);
            sees(R.string.light);
        });
        test("come-back", () -> {
            Keys qr = Keys.fromBytes(luna.h.invite(0).toBytes());
            runOnMainSync(() -> ((MainActivity) screen).joins.scanned(qr));
            type(R.string.your_name, "Eva");
            click(R.string.enter);
            until("in again", 90, () -> radio() != null && radio().hearth.me != 0);
            luna.h.write("te devuelvo esto", Hearth.nobody());
            until("with a message", () -> mine("te devuelvo esto"));
            int eva = radio().hearth.me;
            home();
            click(R.string.more); // she loses everything
            click(R.string.leave);
            click(R.string.leave);
            sees(R.string.light);
            luna.near = false; // and is far from home
            Keys back = Keys.fromBytes(luna.h.invite(eva).toBytes());
            runOnMainSync(() -> ((MainActivity) screen).joins.scanned(back));
            sees(R.string.door);
            sees(R.string.door_far);
            check(radio().hearth.me == 0, "nobody comes back from far away");
            long us = radio().hearth.peers.me;
            luna.near = true;
            luna.nearby();
            luna.h.letIn(us, true);
            until("the QR gives her place back, and asks for nothing", 90, () -> radio() != null && radio().hearth.me == eva && radio().hearth.name.equals("Eva"));
            until("with her history", 90, () -> mine("te devuelvo esto"));
            luna.leaves();
            apart();
        });
    }

    // ---------------------------------------------------------------- how a test is run

    private void test(String name, Job job) throws Exception {
        long start = SystemClock.elapsedRealtime();
        try {
            android.util.Log.i("lumbretest", "begin " + name);
            job.run();
            say("ok " + name + " " + (SystemClock.elapsedRealtime() - start) / 1000 + "s");
        } catch (Throwable e) {
            failed++;
            say("FAILED " + name + ": " + e);
            StringBuilder at = new StringBuilder();
            for (StackTraceElement s : e.getStackTrace()) if (s.getClassName().startsWith("app.lumbre")) at.append(s.getMethodName()).append(':').append(s.getLineNumber()).append(' ');
            say("    at " + at);
            if (name.equals("scanner")) say(seen);
            say("    on the screen: " + words(root(), new StringBuilder()));
            if (Arrays.asList("start-family", "invite-qr", "survives-update", "join").contains(name)) throw new IllegalStateException("the rest depends on " + name);
        }
    }

    private void say(String s) {
        Bundle b = new Bundle();
        b.putString("stream", s + "\n");
        sendStatus(0, b);
        android.util.Log.i("lumbretest", s);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private void until(String what, Callable<Boolean> done) throws Exception {
        until(what, 45, done);
    }

    private void until(String what, int seconds, Callable<Boolean> done) throws Exception {
        long end = SystemClock.elapsedRealtime() + seconds * 1000L;
        for (int n = 1; true; n++) {
            if (n % 20 == 0) ui.setServiceInfo(ui.getServiceInfo()); // Android 8 sometimes remembers an old screen
            try {
                if (done.call()) return;
            } catch (NullPointerException | IllegalStateException e) {
                // Not there yet.
            }
            if (SystemClock.elapsedRealtime() > end) throw new AssertionError("waited in vain: " + what);
            Thread.sleep(150);
        }
    }

    // ---------------------------------------------------------------- the family

    private static Radio radio() {
        return Radio.on;
    }

    private File dir(String name) {
        File d = new File(app.getCacheDir(), "test-" + name + "-" + SystemClock.elapsedRealtime());
        d.mkdirs();
        return d;
    }

    private Item mine(long id) {
        for (Item c : radio().hearth.circles()) for (Item i : radio().hearth.circle(c.circle(), "")) if (i.id == id) return i;
        return null;
    }

    private boolean mine(String text) {
        for (Item c : radio().hearth.circles()) for (Item i : radio().hearth.circle(c.circle(), "")) if (i.text.equals(text)) return true;
        return false;
    }

    private static boolean whole(Pal p) {
        Item i = p.latest(Item.VOICE);
        return i != null && i.whole && i.length > 0;
    }

    private static int voices(Pal p) {
        int n = 0;
        for (Item c : p.h.circles()) for (Item i : p.h.circle(c.circle(), "")) if (i.kind == Item.VOICE) n++;
        return n;
    }

    private static boolean gone(java.lang.ref.WeakReference<View> v) {
        Runtime.getRuntime().gc();
        return v.get() == null;
    }

    /** A GPX file that somebody has chosen, and that takes its time to come. */
    private File slowRoute() throws Exception {
        File f = new File(dir("slow"), "slow.gpx");
        android.system.Os.mkfifo(f.getPath(), 0600);
        runOnMainSync(() -> ((MainActivity) screen).onActivityResult(4, Activity.RESULT_OK, new Intent().setData(android.net.Uri.fromFile(f))));
        return f;
    }

    /** Now it is here, and has been read. */
    private void arrives(File slow, String all) throws Exception {
        try (FileOutputStream out = new FileOutputStream(slow)) {
            out.write(all.getBytes("UTF-8"));
        }
        until("it has been read", () -> Thread.getAllStackTraces().keySet().stream().noneMatch(t -> t.getName().equals("gpx")));
        runOnMainSync(() -> { }); // and what came of it is on the screen
        Thread.sleep(500);
    }

    private String network() {
        String[] name = {null};
        runOnMainSync(() -> name[0] = radio().nearby.network());
        return name[0];
    }

    private String direct() {
        String[] says = {null};
        runOnMainSync(() -> says[0] = radio().nearby.direct());
        return says[0];
    }

    /** All that is drawn now, without holding it. */
    private java.lang.ref.WeakReference<View> onScreen() {
        return new java.lang.ref.WeakReference<>(((android.view.ViewGroup) screen.findViewById(android.R.id.content)).getChildAt(0));
    }

    /** How many open copies of videos there are. */
    private int films() {
        return app.getCacheDir().list((d, name) -> name.startsWith("film")).length;
    }

    private android.net.Uri toGallery(File film) throws Exception {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, "test-" + SystemClock.elapsedRealtimeNanos() + ".mp4");
        v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        android.net.Uri u = app.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        try (java.io.OutputStream out = app.getContentResolver().openOutputStream(u)) {
            Files.copy(film.toPath(), out);
        }
        return u;
    }

    private static int tracks(File film) throws Exception {
        android.media.MediaExtractor from = new android.media.MediaExtractor();
        from.setDataSource(film.getPath());
        int n = from.getTrackCount();
        from.release();
        return n;
    }

    /** The same video without its sound. */
    private static void silence(File film, File to) throws Exception {
        android.media.MediaExtractor from = new android.media.MediaExtractor();
        from.setDataSource(film.getPath());
        android.media.MediaMuxer out = new android.media.MediaMuxer(to.getPath(), android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        for (int i = 0; i < from.getTrackCount(); i++) {
            if (!from.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME).startsWith("video/")) continue;
            out.addTrack(from.getTrackFormat(i));
            from.selectTrack(i);
        }
        out.start();
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(1 << 20);
        android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
        for (int n; (n = from.readSampleData(b, 0)) >= 0; from.advance()) {
            boolean key = (from.getSampleFlags() & android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
            info.set(0, n, from.getSampleTime(), key ? android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            out.writeSampleData(0, b, info);
        }
        out.stop();
        out.release();
        from.release();
    }

    private static byte[] bytes(Pal p, Item i) {
        byte[] all = new byte[i.size];
        check(p.h.read(i, 0, all, 0, all.length) == all.length, "all the bytes");
        return all;
    }

    /** One after the other, as two fingers do. */
    private void keys(boolean down, int... codes) throws Exception {
        for (int code : codes) {
            sendKeySync(new android.view.KeyEvent(down ? android.view.KeyEvent.ACTION_DOWN : android.view.KeyEvent.ACTION_UP, code));
            Thread.sleep(60);
        }
    }

    private void say(Pal who, int tenths) throws Exception {
        if (speech == null) speech = words();
        Item i = who.h.speak(Hearth.nobody());
        byte[] stream = Keys.random(16);
        for (int n = 0; n < tenths; n++) {
            who.h.piece(i, n, speech.get(n % speech.size()), stream);
            Thread.sleep(100);
        }
        who.h.over(i, tenths, stream);
    }

    /** Opens the invitation as an admin does, and reads the QR from the screen. */
    private Keys invitation(Pal back) throws Exception {
        home();
        if (back == null && radio().hearth.others().isEmpty()) click(R.string.invite);
        else {
            click(R.string.more);
            if (back == null) click(R.string.invite);
            else {
                click(R.string.family);
                click("Luna");
                click(R.string.new_phone);
            }
        }
        until("the QR is there", () -> viewOf(R.string.invite_title) instanceof ImageView);
        Bitmap b = ((BitmapDrawable) ((ImageView) viewOf(R.string.invite_title)).getDrawable()).getBitmap();
        int s = 8, w = b.getWidth() * s;
        byte[] grey = new byte[w * w];
        for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) grey[y * w + x] = (byte) (b.getPixel(x / s, y / s) & 255);
        Keys k = Keys.fromBytes(Qr.read(grey, w, w, w));
        check(k != null && k.relay.endsWith(":1883"), "the QR can be read");
        return k;
    }

    // ---------------------------------------------------------------- the screen

    private java.util.Set<?> chosen() throws Exception {
        java.lang.reflect.Field f = MainActivity.class.getDeclaredField("chosen");
        f.setAccessible(true);
        return (java.util.Set<?>) f.get(screen);
    }

    /** The two others, in the order of the app. */
    private String names() {
        return luna.h.me < ben.h.me ? "Luna, Ben" : "Ben, Luna";
    }

    private void open() throws Exception {
        screen = startActivitySync(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        until("Lumbre is on the screen", () -> Radio.screen);
    }

    /** Writing down a run of our own in the middle of an outing that others see. The satellites are ours, and move five metres twice a second. */
    private void shadow(android.location.LocationManager lm, Item trip) throws Exception {
        boolean[] on = {true};
        double[] at = {0, 5, 0}; // metres to the north, how many more each time, and whether it is dark
        Thread legs = new Thread(() -> {
            while (on[0]) {
                at[0] += at[1];
                android.location.Location l = new android.location.Location("gps");
                l.setLatitude(40.95 + at[0] / 111195.);
                l.setLongitude(-3.95);
                l.setAccuracy(5);
                l.setTime(System.currentTimeMillis());
                l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
                try {
                    if (at[2] == 0) lm.setTestProviderLocation("gps", l);
                } catch (RuntimeException e) {
                    // Switched off for a moment.
                }
                SystemClock.sleep(500);
            }
        });
        int seen = luna.h.outings.walk(trip).points.size(), said = luna.h.story.all().size();
        legs.start();
        try {
            home();
            click(R.string.more);
            click(R.string.shadow);
            sees(R.string.shadow_mine);
            click(R.string.shadow_record);
            sees(R.string.shadow_shared);
            sees(R.string.shadow_ready);
            shot("shadow-ready");
            click(R.string.shadow_start);
            until("it is writing", () -> Tracker.getOn() != null);
            sees(R.string.shadow_finish);
            away();
            until("also in the pocket", 90, () -> Tracker.getOn().getEffort().far > 320);
            NotificationManager nm = app.getSystemService(NotificationManager.class);
            check(java.util.Arrays.stream(nm.getActiveNotifications()).anyMatch(n -> n.getId() == 31), "and Android says so");
            open();
            sees(R.string.shadow_finish);
            shot("shadow-live");
            click(R.string.shadow_finish);
            long asked = SystemClock.elapsedRealtime();
            sees(R.string.shadow_finish_ask);
            Thread.sleep(6000);
            long began = Tracker.getOn().getEffort().began;
            click(R.string.shadow_save);
            until("there it is", () -> viewOf(R.string.shadow_shape) != null);
            shot("shadow-one");
            Effort e = Tracker.efforts(app).load(Tracker.efforts(app).all().get(0).id);
            check(e.whole() && e.far > 320 && e.points.size() > 12, "whole: " + e.far + " m, " + e.points.size() + " points, missing " + e.missing);
            check(Tracker.getOn() == null && e.lasted <= asked - began, "until the button, and not until the answer");
            check(luna.h.story.all().size() == said && luna.h.outings.walk(trip).points.size() <= seen + 1 && radio().hearth.outings.outing() != null, "nobody else hears of it, and the outing goes on as it was");

            race(e, at);
            runOnMainSync(() -> ((MainActivity) screen).shadows.list());
            click(R.string.shadow_record);
            sees(R.string.shadow_ready);
            click(R.string.shadow_start);
            until("another one", () -> Tracker.getOn() != null && Tracker.getOn().getEffort().points.size() > 1);
            app.stopService(new Intent(app, Tracker.class)); // as Android does
            until("it is cut off", () -> Tracker.getOn() == null);
            long cut = Tracker.broken(app).id;
            lm.setTestProviderEnabled("gps", false);
            open();
            click(R.string.shadow_go_on);
            sees(R.string.shadow_off);
            sees(R.string.shadow_keep);
            check(Tracker.getOn() == null && Tracker.broken(app).id == cut, "without satellites it does not go on blindly, and is still there");
            lm.setTestProviderEnabled("gps", true);
            runOnMainSync(() -> { // back from the settings
                ((MainActivity) screen).shadows.pause();
                ((MainActivity) screen).shadows.resume();
            });
            until("it goes on", () -> Tracker.getOn() != null && Tracker.getOn().getEffort().points.size() > 3);
            check(Tracker.getOn().getEffort().id == cut, "the same one");
            lm.setTestProviderEnabled("gps", false);
            sees(R.string.shadow_off);
            sees(R.string.shadow_settings);
            lm.setTestProviderEnabled("gps", true);
            click(R.string.shadow_finish);
            click(R.string.shadow_discard);
            sees(R.string.shadow_delete_sure);
            click(R.string.shadow_discard);
            until("thrown away", () -> Tracker.getOn() == null && Tracker.efforts(app).all().size() == 1);
            runOnMainSync(() -> ((MainActivity) screen).shadows.one(e.id));
            click(R.string.shadow_delete);
            sees(R.string.shadow_delete_sure);
            click(R.string.shadow_delete);
            until("nothing is left", () -> Tracker.efforts(app).all().isEmpty());

            Effort day = new Effort(1); // twelve hours, with a hole
            for (int n = 0; n < 21_600; n++) if (n < 9000 || n > 9100) day.add(n * 2000, 40_850_000 + (int) (20_000 * Math.sin(n / 300.)) + n * 3, -3_950_000 + (int) (30_000 * Math.cos(n / 700.)), 4);
            runOnMainSync(() -> {
                TrackView v = new TrackView(app, day.points);
                long t = SystemClock.elapsedRealtime();
                v.layout(0, 0, 1000, 600);
                Bitmap b = Bitmap.createBitmap(1000, 600, Bitmap.Config.ARGB_8888);
                for (int n = 0; n < 5; n++) v.draw(new android.graphics.Canvas(b));
                t = SystemClock.elapsedRealtime() - t;
                int dots = 0;
                for (int x = 0; x < 1000; x += 5) for (int y = 0; y < 600; y += 5) if (b.getPixel(x, y) == Screen.FLAME) dots++;
                check(dots > 50 && t < 1500, "twelve hours are drawn at once: " + t + " ms, " + dots);
            });
        } finally {
            on[0] = false;
            legs.join();
            runOnMainSync(() -> { if (Tracker.getOn() != null) Tracker.getOn().discard(); });
        }
    }

    /** Does it say this anywhere on the page, also where one would have to scroll? */
    private static boolean written(View v, String text) {
        if (v instanceof android.widget.TextView && text.contentEquals(((android.widget.TextView) v).getText())) return true;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (written(((ViewGroup) v).getChildAt(i), text)) return true;
        return false;
    }

    /** The button that says this, or null. */
    private static View button(View v, String text) {
        if (v instanceof android.widget.Button && text.contentEquals(((android.widget.Button) v).getText())) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View f = button(((ViewGroup) v).getChildAt(i), text);
            if (f != null) return f;
        }
        return null;
    }

    /** The same way again, nearly twice as fast: 18 metres a second and not 10. */
    private void race(Effort then, double[] at) throws Exception {
        double start = (then.points.get(0)[1] / 1e6 - 40.95) * 111195;
        at[1] = 0;
        at[0] = start + 25;
        click(R.string.shadow_race);
        until("beyond the start", () -> find(root(), app.getString(R.string.shadow_past, 25).substring(0, 8), 1) != null);
        check(Tracker.getOn() == null, "from there one does not begin");
        at[0] = start - 500;
        until("far from it", () -> find(root(), app.getString(R.string.shadow_far, 500, app.getResources().getStringArray(R.array.winds)[0]), 1) != null);
        at[0] = start - 20;
        sees(R.string.shadow_before);
        shot("race-ready");
        click(R.string.shadow_start);
        sees(R.string.shadow_cross);
        sees(R.string.shadow_shared);
        check(Tracker.getOn().getLine() != null, "the clock waits for the line");
        check(Tracker.getOn().getTeller() == null, "nobody speaks unless one asks for it");
        until("no headphones here", () -> written(screen.getWindow().getDecorView(), app.getString(R.string.shadow_voice_first))); // on a small screen it is further down
        click(R.string.shadow_voice);
        Thread.sleep(1000);
        check(Teller.Companion.chosen(app) == null && Tracker.getOn().getTeller() == null, "without headphones there is nothing to say yes to");
        Teller.Companion.choose(app, "8 x Buds", "Buds"); // as if they had been here
        runOnMainSync(() -> Tracker.getOn().hear());
        until("the speech of Android is awake", 30, () -> Tracker.getOn().getTeller() != null && Tracker.getOn().getTeller().getAble() != null);
        boolean able = Tracker.getOn().getTeller().getAble();
        String why = able ? app.getString(R.string.shadow_voice_wait, "Buds") : app.getString(R.string.shadow_voice_none);
        until(why, () -> written(screen.getWindow().getDecorView(), why));
        boolean[] said = new boolean[1];
        runOnMainSync(() -> said[0] = Tracker.getOn().getTeller().say("one"));
        check(!said[0], "without headphones it is silent, with a voice or without: " + able);
        check(Teller.Companion.gap(app, 65.4).contains("5") && !Teller.Companion.gap(app, 65.4).contains("\u25b2") && Teller.Companion.gap(app, -1).equals(app.getString(R.string.shadow_level)), "words, and not signs: " + Teller.Companion.gap(app, 65.4));
        shot("race-voice");
        at[2] = 1; // no satellites
        Thread.sleep(12_000);
        at[0] = start + 15;
        at[2] = 0;
        sees(R.string.shadow_missed);
        check(Tracker.getOn().getLine() != null, "nobody saw when it was crossed: it does not guess");
        at[0] = start - 20;
        sees(R.string.shadow_cross);
        click(app.getString(android.R.string.cancel));
        until("never mind", () -> Tracker.getOn() == null);
        check(Tracker.efforts(app).all().size() == 1, "nothing is kept of it");

        runOnMainSync(() -> ((MainActivity) screen).shadows.one(then.id));
        at[0] = start - 12;
        click(R.string.shadow_race);
        sees(R.string.shadow_before);
        runOnMainSync(() -> { // off at once: what the radio sees first may be beyond the line
            ((android.widget.Button) button(screen.getWindow().getDecorView(), app.getString(R.string.shadow_start))).performClick();
            at[1] = 9;
        });
        until("it is crossed", () -> Tracker.getOn() != null && Tracker.getOn().getLine() == null);
        until("ahead", () -> find(root(), "\u25b2", 1) != null);
        sees(R.string.shadow_shared);
        shot("race-live");
        until("the finish comes by itself", 60, () -> Tracker.getOn() == null);
        at[1] = 5;
        Effort now = Tracker.efforts(app).all().get(0);
        check(now.verdict == Effort.WON && now.against == then.id && now.gap > 5000 && now.gap < 25_000, "won: " + now.verdict + " by " + now.gap + " ms, " + now.lasted + " and then " + then.lasted);
        sees(Tracker.Companion.verdict(app, now, false));
        shot("race-won");
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        check(java.util.Arrays.stream(nm.getActiveNotifications()).anyMatch(n -> n.getId() == 32), "and a notice says so, for a pocket");
        until("after the last word nothing of it stays", () -> java.util.Arrays.stream(nm.getActiveNotifications()).noneMatch(n -> n.getId() == 31));
        Teller.Companion.choose(app, null, null);
        nm.cancel(32);
        Tracker.efforts(app).delete(now.id);

        // Standing some metres before the recorded end, and saying that this is it
        at[1] = 0;
        at[0] = start - 12;
        runOnMainSync(() -> ((MainActivity) screen).shadows.one(then.id));
        click(R.string.shadow_race);
        sees(R.string.shadow_before);
        runOnMainSync(() -> {
            ((android.widget.Button) button(screen.getWindow().getDecorView(), app.getString(R.string.shadow_start))).performClick();
            at[1] = 9;
        });
        until("nearly", 60, () -> Tracker.getOn().getRace().left() < 90);
        at[1] = 2;
        until("a few metres before it", 60, () -> Tracker.getOn().getRace().left() < 16);
        at[1] = 0;
        click(R.string.shadow_finish);
        click(R.string.shadow_save);
        until("it has ended", () -> Tracker.getOn() == null);
        at[1] = 5;
        Effort near = Tracker.efforts(app).all().get(0);
        check(near.against == then.id && near.verdict != Effort.LEFT && near.verdict != Effort.NONE, "this was the finish: " + near.verdict + ", " + near.gap + " ms");
        Tracker.efforts(app).delete(near.id);
    }

    private void away() throws Exception {
        ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
        until("Lumbre is in the background", () -> !Radio.screen);
        Thread.sleep(500);
    }

    private void back() {
        ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
    }

    private void home() throws Exception {
        if (!Radio.screen) open();
        for (int n = 0; n < 6 && find(app.getString(R.string.more)) == null; n++) {
            answer(""); // a question may be in front, ours or Android's
            if (find(app.getString(R.string.more)) != null) break;
            back();
            long end = SystemClock.elapsedRealtime() + 4000; // a slow phone needs a moment, and a second "back" would leave
            while (Radio.screen && find(app.getString(R.string.more)) == null && find(app.getString(R.string.navigate_back)) == null && SystemClock.elapsedRealtime() < end) Thread.sleep(200);
            Thread.sleep(700);
            if (!Radio.screen) {
                open();
                for (long until = SystemClock.elapsedRealtime() + 8000; SystemClock.elapsedRealtime() < until; Thread.sleep(200)) // or the next "back" would leave again before anything is there
                    if (find(app.getString(R.string.more)) != null || find(app.getString(R.string.navigate_back)) != null) break;
            }
        }
        sees(R.string.more);
        java.lang.reflect.Field f = MainActivity.class.getDeclaredField("chosen");
        f.setAccessible(true);
        runOnMainSync(() -> {
            try {
                ((java.util.Set<?>) f.get(screen)).clear();
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        });
        radio().changed();
        waitForIdleSync();
    }

    /** The conversation with everybody. */
    private String late() {
        for (StatusBarNotification n : app.getSystemService(NotificationManager.class).getActiveNotifications())
            if (n.getId() == 9) return String.valueOf(n.getNotification().extras.get(android.app.Notification.EXTRA_TITLE));
        return "";
    }

    private void chat() throws Exception {
        home();
        clickStart(app.getString(R.string.messages));
        long end = SystemClock.elapsedRealtime() + 3000; // with private conversations, a list comes first
        while (find(app.getString(R.string.write)) == null && SystemClock.elapsedRealtime() < end) {
            AccessibilityNodeInfo n = find(root(), app.getString(R.string.everybody), 2); // perhaps with a number behind
            if (n != null) press(n, AccessibilityNodeInfo.ACTION_CLICK);
            Thread.sleep(300);
        }
        sees(R.string.write);
    }

    /** What the campfire shows above somebody. */
    private static String spot(String type, String name, double lat, double lon) {
        return "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[" + lon + "," + lat + "]},\"properties\":{\"tipo\":\"" + type + "\",\"etiqueta\":\"" + name + "\"}}";
    }

    private static void headsetKeys() {
        Headset.Buttons b = new Headset.Buttons(0);
        int play = android.view.KeyEvent.KEYCODE_MEDIA_PLAY, pause = android.view.KeyEvent.KEYCODE_MEDIA_PAUSE;
        int toggle = android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        check(b.command(1000, toggle, 4000, 4000, false) == 0, "initial autoplay ignored");
        check(b.command(10123, toggle, 5000, 5000, false) == 0, "an app cannot start a transmission");
        check(b.command(1000, toggle, 5000, 8000, false) == 0, "old press");
        check(b.command(1000, pause, 5000, 5000, false) == 0, "pause cannot start");
        check(b.command(1000, play, 6000, 6000, false) == Headset.Buttons.CONFIRM, "autoplay cannot start");
        check(b.command(1000, play, 6100, 6110, false) == 0, "duplicate press");
        check(b.command(1000, play, 9500, 9500, false) == Headset.Buttons.CONFIRM, "confirmation expired");
        check(b.command(1000, play, 10400, 10400, false) == Headset.Buttons.BEGIN, "confirm play");
        check(b.command(1000, pause, 11000, 11000, true) == Headset.Buttons.END, "stop");
        check(b.command(1002, toggle, 12000, 12000, false) == Headset.Buttons.CONFIRM, "a single toggle may also be autoplay");
        check(b.command(1002, toggle, 13000, 13000, false) == Headset.Buttons.BEGIN, "second gesture begins");
        check(b.command(1002, toggle, 14000, 14000, true) == Headset.Buttons.END, "one gesture stops");
        check(b.command(1000, play, 15000, 15000, false) == Headset.Buttons.CONFIRM, "new request");
        check(b.command(1002, play, 16000, 16000, false) == Headset.Buttons.CONFIRM, "different controller");
        check(b.command(1002, toggle, 17000, 17000, false) == Headset.Buttons.CONFIRM, "different key");
        b.cooldown(17500);
        check(b.command(1002, toggle, 18000, 18000, false) == 0, "route change cancels confirmation");
    }

    /** On the mountain, with the map open. The satellites have just said that we are at 40.85, -3.95. */
    private void guide(android.location.LocationManager lm) throws Exception {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        until("water is near", () -> {
            for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) if (n.getId() == 10) {
                String t = String.valueOf(n.getNotification().extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT));
                return t.contains("Fuente Fría") && t.contains("280 m") && t.contains(app.getResources().getStringArray(R.array.winds)[0]) && !t.contains("Zabala") && t.contains(app.getString(R.string.near_dry));
            }
            return false;
        });
        nm.cancel(10);
        radio().nearby(new int[]{40_850_100, -3_950_000});
        Thread.sleep(1000);
        for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) check(n.getId() != 10, "each is said once");
        Item his = luna.h.outings.go("too", System.currentTimeMillis() + 3_600_000, java.util.Collections.singleton(radio().hearth.me));
        luna.h.outings.here(System.currentTimeMillis() + 1000, 40.8515, -3.9485);
        until("Luna is out too", () -> radio().hearth.outings.mates(0).size() == 1);
        runOnMainSync(() -> ((MainActivity) screen).outings.outing());
        test("mountain-guide", () -> {
            sees(R.string.im_back);
            until("what is ahead", () -> {
                android.location.Location l = new android.location.Location("gps");
                l.setLatitude(40.8501);
                l.setLongitude(-3.95);
                l.setAccuracy(5);
                l.setTime(System.currentTimeMillis());
                l.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
                lm.setTestProviderLocation("gps", l);
                Thread.sleep(500);
                return find(root(), "Refugio Zabala", 1) != null && find(root(), "Fuente Fría", 1) != null && find(root(), "Peñalara", 1) != null;
            });
        });
        shot("mountain");
        luna.h.outings.back(his, his.due, true);
        back();
    }

    /** For whoever wants to see how it looks: test/device/shots.py takes them out of the log. */
    private void shot(String name) {
        Bitmap b = ui.takeScreenshot();
        if (b == null) return;
        b = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 420, 420 * b.getHeight() / b.getWidth(), true);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 70, o);
        String s = android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP);
        for (int i = 0; i * 900 < s.length(); i++) {
            Bundle part = new Bundle();
            part.putString("stream", "SHOT " + name + " " + i + " " + s.substring(i * 900, Math.min(s.length(), i * 900 + 900)) + "\n");
            sendStatus(0, part);
        }
    }

    private static AccessibilityNodeInfo editable(AccessibilityNodeInfo n) {
        if (n == null || n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo in = editable(n.getChild(i));
            if (in != null) return in;
        }
        return null;
    }

    /** Intercept the handoff so no coordinates reach a third party during tests. */
    private void pointLink() throws Exception {
        click(R.string.garmin);
        sees(R.string.point_maps_help);
        java.util.concurrent.atomic.AtomicReference<Intent> opened = new java.util.concurrent.atomic.AtomicReference<>();
        Instrumentation.ActivityMonitor receiver = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                opened.set(intent);
                return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        addMonitor(receiver);
        try {
            click(R.string.point_open);
            until("handed over the point", () -> opened.get() != null);
        } finally {
            removeMonitor(receiver);
        }
        Intent link = opened.get();
        String pin = "https://www.google.com/maps/search/?api=1&query=40.850000%2C-3.956000";
        check(Intent.ACTION_VIEW.equals(link.getAction()) && "com.google.android.apps.maps".equals(link.getPackage())
                && pin.equals(link.getDataString()) && link.getExtras() == null, "only the pin for Maps");
    }

    /** With a lock on the phone. */
    private void export(Pal luna) throws Exception {
        click(R.string.more);
        click(R.string.take);
        take();
        String all = shell("find /sdcard/Pictures/Lumbre -type f");
        check(all.contains("/" + app.getString(R.string.take_words_folder) + "/" + app.getString(R.string.everybody) + ".html") && all.contains(".m4a") && all.contains(".jpg") && all.contains(".mp4"), "all of it:\n" + all);
        int files = all.split("\n").length;
        shell("find /sdcard/Pictures/Lumbre -name *.m4a -exec cp {} /data/local/tmp/voice.m4a ;"); // no shell reads this: nothing needs quotes
        File copy = new File(dir("export"), "voice.m4a");
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("cat /data/local/tmp/voice.m4a")); FileOutputStream out = new FileOutputStream(copy)) {
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        }
        android.media.MediaMetadataRetriever m = new android.media.MediaMetadataRetriever();
        m.setDataSource(copy.getPath());
        long ms = Long.parseLong(m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
        m.release();
        say("   a voice of " + ms + " ms in " + copy.length() + " bytes");
        check(ms > 900 && copy.length() < ms * 7 + 4000, "it can be heard, and is small");
        click(R.string.more);
        click(R.string.take);
        take();
        check(shell("find /sdcard/Pictures/Lumbre -type f").split("\n").length == files, "once more, and nothing is there twice");
        click(R.string.more);
        click(R.string.family);
        click("Luna");
        click(R.string.take);
        sees(app.getString(R.string.take_title, "Luna"));
        click(android.R.string.cancel);
    }

    /** Through Android's own screens: first the lock, then where the person chooses the folder. */
    private void take() throws Exception {
        click(R.string.take_where);
        long[] typed = {0};
        String[] seen = {""};
        try {
            until("Android asks who we are, and then where", 90, () -> {
                AccessibilityNodeInfo now = root();
                String who = now == null ? "nobody" : String.valueOf(now.getPackageName());
                if (!seen[0].endsWith(who)) seen[0] += " " + who;
                if (who.contains("documentsui")) return true;
                if (now != null && !who.equals(app.getPackageName()) && SystemClock.elapsedRealtime() - typed[0] > 8000) {
                    Thread.sleep(1500); // it is there, and still moving
                    AccessibilityNodeInfo box = editable(root());
                    if (box != null) box.performAction(AccessibilityNodeInfo.ACTION_FOCUS); // Android 8 may have put it on "Cancel"
                    shell("input text 1234");
                    Thread.sleep(500);
                    shell("input keyevent 66");
                    typed[0] = SystemClock.elapsedRealtime();
                }
                return false;
            });
        } catch (AssertionError e) {
            say("   the screens were:" + seen[0]);
            throw e;
        }
        String done = app.getString(R.string.take_done, 1, 2, 3).split("\n")[0];
        until("the copy is there", 120, () -> {
            for (String w : new String[]{"USE THIS FOLDER", "Use this folder", "ALLOW", "Allow", "SELECT", "Select"}) {
                AccessibilityNodeInfo n = find(root(), w, 0);
                if (n != null && n.isEnabled()) press(n, AccessibilityNodeInfo.ACTION_CLICK);
            }
            Thread.sleep(700);
            return find(root(), done, 1) != null;
        });
        click(android.R.string.ok);
    }

    private FireView.Seat seat(Pal p) throws Exception {
        FireView.Seat[] out = {new FireView.Seat()};
        runOnMainSync(() -> {
            FireView fire = ((MainActivity) screen).fires.getFire();
            if (fire != null) for (FireView.Seat s : fire.seats) if (s.id == p.h.me) out[0] = s;
        });
        return out[0];
    }

    private int sign(Pal p, int kind) throws Exception {
        int[] out = {-1};
        runOnMainSync(() -> {
            FireView fire = ((MainActivity) screen).fires.getFire();
            if (fire != null) for (FireView.Seat s : fire.seats) if (s.id == p.h.me) out[0] = s.signs[kind];
        });
        return out[0];
    }

    private void pick(Pal p) throws Exception {
        FireView fire = ((MainActivity) screen).fires.getFire();
        runOnMainSync(() -> fire.onHold.accept((long) p.h.me));
    }

    private AccessibilityNodeInfo root() {
        AccessibilityNodeInfo r = ui.getRootInActiveWindow(); // none for a while after a dialog has closed
        if (r == null) for (android.view.accessibility.AccessibilityWindowInfo w : ui.getWindows()) // the highest one first
            if (w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && (r = w.getRoot()) != null) break;
        if (r != null) r.refresh();
        return r;
    }

    private static String text(AccessibilityNodeInfo n) {
        CharSequence t = n.getText(), d = n.getContentDescription();
        return d != null && d.length() > 0 ? d.toString() : t != null ? t.toString() : ""; // as it is read aloud
    }

    private static String words(AccessibilityNodeInfo n, StringBuilder s) {
        if (n == null) return s.toString();
        if (!text(n).isEmpty()) s.append('[').append(text(n)).append("] ");
        for (int i = 0; i < n.getChildCount(); i++) words(n.getChild(i), s);
        return s.toString();
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo n, String what, int how) {
        if (n == null) return null;
        String t = text(n);
        if (n.isVisibleToUser() && (how == 0 ? t.equalsIgnoreCase(what) || Build.VERSION.SDK_INT >= 26 && n.getHintText() != null && what.contentEquals(n.getHintText()) && n.isEditable()
                : how == 1 ? t.contains(what) : t.startsWith(what))) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = find(n.getChild(i), what, how);
            if (f != null) return f;
        }
        return null;
    }

    private AccessibilityNodeInfo find(String what) {
        return find(root(), what, 0);
    }

    /** The pals never pause, as real phones do, and so would seem to be here for half an hour after leaving. */
    private void apart() throws Exception {
        java.lang.reflect.Field traces = Roads.class.getDeclaredField("traces");
        traces.setAccessible(true);
        Object all = radio().here.roads;
        synchronized (all) {
            ((java.util.Map<?, ?>) traces.get(all)).clear();
        }
    }

    /** Lumbre asks a few things by itself, once. We answer them as they come. */
    private void answer(String wanted) {
        for (int q : new int[]{R.string.battery_help, R.string.second, R.string.memory_help}) {
            if (app.getString(q).equals(wanted) || find(root(), app.getString(q).split("\n")[0], 1) == null) continue;
            AccessibilityNodeInfo no = find(app.getString(q == R.string.memory_help ? android.R.string.ok : R.string.later));
            if (no != null) press(no, AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int q : new int[]{R.string.reach_always, R.string.reach_once, R.string.reach_no, R.string.no_cover}) if (app.getString(q).equals(wanted)) return;
        if (find(app.getString(R.string.no_cover)) != null && find(app.getString(R.string.reach_no)) != null) press(find(app.getString(R.string.reach_no)), AccessibilityNodeInfo.ACTION_CLICK);
        AccessibilityNodeInfo slow = find(root(), "isn't responding", 1); // the emulator, not us
        if (slow != null && find("Wait") != null) press(find("Wait"), AccessibilityNodeInfo.ACTION_CLICK);
    }

    private AccessibilityNodeInfo wait(String what, int how) throws Exception {
        AccessibilityNodeInfo[] n = {null};
        until("\"" + what + "\" on the screen", () -> {
            answer(what);
            return (n[0] = find(root(), what, how)) != null;
        });
        return n[0];
    }

    private void sees(int text) throws Exception {
        wait(app.getString(text), 1);
    }

    private void sees(String text) throws Exception {
        wait(text, 1);
    }

    /** Something to do, or in so many days something that happens. */
    private static void plan(Camp c, java.util.Set<Integer> people, String text, int days) {
        Task t = c.hearth.tasks.add(people);
        c.hearth.tasks.write(t, Task.TEXT, Tasks.text(text));
        if (days == 0) return;
        java.time.LocalDate d = java.time.LocalDate.now().plusDays(days);
        c.hearth.tasks.write(t, Task.EVENT, Task.flag(true));
        c.hearth.tasks.write(t, Task.DAY, Task.number(d.getYear() * 10_000 + d.getMonthValue() * 100 + d.getDayOfMonth()));
    }

    /** The number on the handle of the drawer. */
    private int forUs() {
        String plans = app.getString(R.string.plans);
        for (int n = 1; n < 100; n++) if (view(screen.getWindow().getDecorView(), plans + ". " + app.getString(R.string.for_you, n)) != null) return n;
        return viewOf(R.string.plans) == null ? -1 : 0;
    }

    private void shut() throws Exception {
        back();
        until("the drawer is closed", () -> find(root(), app.getString(R.string.everything), 0) == null);
        sees(R.string.more);
    }

    /** It may be further down. */
    private void below(String text) throws Exception {
        until("\"" + text + "\" further down", () -> find(root(), text, 1) != null || scroll(root()) && false);
    }

    private static boolean press(AccessibilityNodeInfo n, int action) {
        for (; n != null; n = n.getParent()) if (action == AccessibilityNodeInfo.ACTION_CLICK ? n.isClickable() : n.isLongClickable()) return n.performAction(action);
        return false;
    }

    private void click(int text) throws Exception {
        click(app.getString(text));
    }

    private void click(String text) throws Exception {
        click(text, 0);
    }

    private void clickStart(String text) throws Exception {
        click(text, 2);
    }

    private void click(String text, int how) throws Exception {
        until("tap \"" + text + "\"", () -> {
            answer(text);
            AccessibilityNodeInfo n = find(root(), text, how);
            if (n == null) n = find(root(), text + "  \u2605\n", 2); // in the list of the family, with more behind
            if (n == null) n = find(root(), text + "\n", 2);
            if (n == null) scroll(root());
            return n != null && press(n, AccessibilityNodeInfo.ACTION_CLICK);
        });
        Thread.sleep(500);
    }

    private static boolean scroll(AccessibilityNodeInfo n) {
        if (n == null) return false;
        if (n.isScrollable() && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true;
        for (int i = 0; i < n.getChildCount(); i++) if (scroll(n.getChild(i))) return true;
        return false;
    }

    private void longClick(String text) throws Exception {
        until("hold \"" + text + "\"", () -> press(find(text), AccessibilityNodeInfo.ACTION_LONG_CLICK));
        Thread.sleep(500);
    }

    private void type(int hint, String text) throws Exception {
        type(app.getString(hint), text);
    }

    /** Fills in the field with this hint, or the only one there is. */
    private void type(String hint, String text) throws Exception {
        Bundle b = new Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        until("write in \"" + hint + "\"", () -> {
            answer(hint);
            AccessibilityNodeInfo n = editable(root(), hint);
            return n != null && n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        });
        Thread.sleep(300);
    }

    private static AccessibilityNodeInfo editable(AccessibilityNodeInfo n, String hint) {
        if (n == null) return null;
        if (n.isEditable() && n.isVisibleToUser() && n.getHintText() != null && hint.contentEquals(n.getHintText())) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = editable(n.getChild(i), hint);
            if (f != null) return f;
        }
        return null;
    }

    private java.util.Set<Long> gallery() {
        return gallery(false);
    }

    /** The photos that there are, also those that wait to be whole if we ask for them. */
    private java.util.Set<Long> gallery(boolean waiting) {
        android.net.Uri all = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        android.os.Bundle how = null;
        if (waiting && Build.VERSION.SDK_INT == 29) all = MediaStore.setIncludePending(all);
        if (waiting && Build.VERSION.SDK_INT >= 30) {
            how = new android.os.Bundle();
            how.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
        }
        java.util.Set<Long> out = new java.util.HashSet<>();
        try (android.database.Cursor c = app.getContentResolver().query(all, new String[]{"_id"}, how, null)) {
            while (c != null && c.moveToNext()) out.add(c.getLong(0));
        }
        return out;
    }

    private static void views(View v, String description, List<View> out) {
        if (v.getContentDescription() != null && description.contentEquals(v.getContentDescription())) out.add(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) views(((ViewGroup) v).getChildAt(i), description, out);
    }

    private View viewOf(int description) {
        return view(screen.getWindow().getDecorView(), app.getString(description));
    }

    private static View view(View v, String description) {
        if (v.getContentDescription() != null && description.contentEquals(v.getContentDescription())) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View f = view(((ViewGroup) v).getChildAt(i), description);
            if (f != null) return f;
        }
        return null;
    }

    private long down;

    private void touch(View v, int action) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at[0] + v.getWidth() / 2f, at[1] + v.getHeight() / 2f, 0);
        e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        sendPointerSync(e);
    }

    /** Down and up at once. In two steps a slow phone takes it for a long press, and nothing is marked. */
    private void tapOn(View v) {
        runOnMainSync(() -> {
            long now = SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent e = MotionEvent.obtain(now, now, action, v.getWidth() / 2f, v.getHeight() / 2f, 0);
                v.dispatchTouchEvent(e);
                e.recycle();
            }
        });
    }

    /** Can these words be read in any notification, also when it is opened? */
    private boolean outside(String words) {
        for (StatusBarNotification n : app.getSystemService(NotificationManager.class).getActiveNotifications()) {
            android.os.Bundle all = n.getNotification().extras;
            for (String part : all.keySet()) {
                Object says = all.get(part);
                if ((says instanceof Object[] ? Arrays.toString((Object[]) says) : String.valueOf(says)).contains(words)) return true;
            }
        }
        return false;
    }

    /** Does the phone ring, as for a telephone call? What Android plays at this moment, and for what. */
    private boolean rings() {
        StringBuilder all = new StringBuilder();
        boolean yes = false;
        for (android.media.AudioPlaybackConfiguration c : app.getSystemService(android.media.AudioManager.class).getActivePlaybackConfigurations()) {
            all.append(c.getAudioAttributes().getUsage()).append(' ');
            yes |= c.getAudioAttributes().getUsage() == android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE;
        }
        android.util.Log.i("lumbretest", "sounds: " + all);
        return yes;
    }

    /** Does this keep the phone awake now? Android also writes down what did so before, in another way. */
    private boolean awakeFor(String what) throws Exception {
        return java.util.regex.Pattern.compile("PARTIAL_WAKE_LOCK\\s+'" + what + "'").matcher(shell("dumpsys power")).find();
    }

    /** How many microphones are open for a call. */
    private int recordings() {
        int n = 0;
        for (android.media.AudioRecordingConfiguration c : app.getSystemService(android.media.AudioManager.class).getActiveRecordingConfigurations())
            if (c.getClientAudioSource() == android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION) n++;
        return n;
    }

    private String notified(int id) {
        StringBuilder all = new StringBuilder();
        for (StatusBarNotification n : app.getSystemService(NotificationManager.class).getActiveNotifications())
            if (n.getId() == id) all.append(n.getNotification().extras.getCharSequence("android.title")).append(": ").append(n.getNotification().extras.getCharSequence("android.text")).append(" #").append(n.getNotification().number).append('\n');
        return all.toString();
    }

    private void network(String what) throws Exception {
        String who = Build.VERSION.SDK_INT < 28 ? "su 0 " : ""; // Android 8 lets only root do it
        shell(who + "svc wifi " + what);
        shell(who + "svc data " + what);
    }

    private String shell(String command) throws Exception {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toString();
        }
    }

    private static List<File> everything(File dir) {
        List<File> out = new java.util.ArrayList<>();
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) {
            if (f.getName().startsWith("test-") || Files.isSymbolicLink(f.toPath())) continue;
            if (f.isDirectory()) out.addAll(everything(f));
            else out.add(f);
        }
        return out;
    }
}
