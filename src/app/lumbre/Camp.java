package app.lumbre;

import android.content.SharedPreferences;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One tribe on this phone: its keys, its memory and what we want to hear of it. Tribes know nothing of each other;
 * they only share the roads, which are Radio's.
 */
final class Camp implements Hearth.World {
    static final int HERE = 0, ALWAYS = 1, REST = 2; // when we hear it: while we are in it, from anywhere, or only when we play it

    final Radio radio;
    final int id;                     // on this phone only
    final Roads roads = new Roads();  // how its people reach us. Nobody of another tribe can say that they are near
    final List<byte[]> follows = new CopyOnWriteArrayList<>();
    final Hearth hearth;
    long nextCleanup;                 // elapsed time, on the main thread
    volatile long mute, glance;       // none of its own places answers since then, or 0. Looking at the spare until

    Camp(Radio radio, int id, Keys keys) {
        this.radio = radio;
        this.id = id;
        SharedPreferences p = Vault.prefs(radio);
        mute = android.os.SystemClock.elapsedRealtime();
        hearth = new Hearth(this, Vault.disk(radio, id), keys, p.getString("name", ""), p.getInt("animal", 0));
        hearth.version = Vault.version(radio);
        hearth.days.on(p.getBoolean("grow", true));
        if (!keys.isBlank() && hearth.holdsKeys()) Vault.save(radio, id, keys.blank()); // the secret lives on in the sealed files, and moves forward there
    }

    /** What its owner calls it. Only on this phone. */
    String name() {
        String s = Vault.prefs(radio).getString("camp." + id, "");
        return s.isEmpty() ? radio.getString(R.string.my_tribe) : s;
    }

    boolean nameless() {
        return Vault.prefs(radio).getString("camp." + id, "").isEmpty();
    }

    void call(String name) {
        Vault.prefs(radio).edit().putString("camp." + id, name).apply();
        radio.changed();
    }

    void pin(boolean yes) {
        Vault.prefs(radio).edit().putBoolean("camp.pin." + id, yes).apply();
        radio.changed();
    }

    /** When to hear it, from now on. */
    void hear(int mode) {
        Vault.prefs(radio).edit().putInt("camp.ears." + id, mode).apply();
        radio.ears();
        radio.changed();
    }

    int mode() {
        return Vault.prefs(radio).getInt("camp.ears." + id, HERE);
    }

    boolean pinned() {
        return Vault.prefs(radio).getBoolean("camp.pin." + id, false);
    }

    /** Do we hear it now, if our ears are open? */
    boolean audible() {
        return mode() == ALWAYS || mode() == HERE && radio.here == this;
    }

    boolean meets(String place) {
        Server s = hearth.server();
        return s.places().contains(place) || s.spare().equals(place);
    }

    String called(int person) {
        Tribe.Person p = hearth.tribe.get(person);
        return p == null || p.name.isEmpty() ? "?" : hearth.unproven(person) ? radio.getString(R.string.maybe, p.name) : p.name;
    }

    /** With the name of the tribe, if there are several. */
    String title(String text) {
        return radio.camps.size() < 2 ? text : name() + " \u00b7 " + text;
    }

    // ---------------------------------------------------------------- what Hearth asks and tells

    @Override
    public long now() {
        return radio.now();
    }

    @Override
    public void send(Packet p, byte[] stream, int seq, Keys key) {
        radio.send(this, p, stream, seq, key);
    }

    @Override
    public void keys() {
        radio.keys();
    }

    @Override
    public void later(Runnable r, long ms) {
        radio.later(r, ms);
    }

    @Override
    public void changed() {
        radio.changed();
    }

    @Override
    public void arrived(Item i) {
        radio.arrived(this, i);
    }

    @Override
    public void removed(Item i) {
        radio.removed(this, i);
    }

    @Override
    public boolean canWarn() {
        return radio.canWarn();
    }

    @Override
    public void back(Item i) {
        radio.back(this, i);
    }

    @Override
    public void asked(Tribe.Person by, Task t) {
        radio.asked(this, by, t);
    }

    @Override
    public void alarm(Thing t) {
        radio.alarm(this, t);
    }

    @Override
    public void places() {
        radio.tune();
    }

    @Override
    public void piece(Item i, int n, byte[] audio) {
        radio.piece(this, i, n, audio);
    }

    @Override
    public void over(Item i) {
        radio.over(this, i);
    }

    @Override
    public void news(int what, Tribe.Person p) {
        radio.news(this, what, p);
    }

    @Override
    public boolean near(long device) {
        return radio.near(this, device);
    }

    @Override
    public boolean roomy() {
        return radio.roomy();
    }

    @Override
    public void follow(byte[] media, boolean yes) {
        radio.follow(this, media, yes);
    }
}
