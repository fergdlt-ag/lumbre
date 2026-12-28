package app.lumbre;

import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import java.io.IOException;
import java.util.Map;

/**
 * How the version of GitHub renews itself: an admin tries it and approves it, and the others install exactly that file.
 * This is a part that can be taken out. The version of Google Play has another Updates, which does nothing.
 */
final class Updates {
    static final int NEWS = R.string.up_news; // what a notification says when an admin has approved a version

    private final MainActivity a;

    Updates(MainActivity a) {
        this.a = a;
    }

    static void channels(Context c, NotificationManager nm) {
        nm.createNotificationChannel(new NotificationChannel("guard", c.getString(R.string.ch_guard), NotificationManager.IMPORTANCE_HIGH));
    }

    /** A notification was tapped. True if it was one of ours. */
    boolean obey(String what) {
        if (what.equals("review")) {
            if (Radio.on != null && Radio.on.hearth.admin()) review();
        } else if (what.equals("update")) {
            Approval ready = pending();
            if (ready != null) update(ready);
        } else return false;
        return true;
    }

    void menu(Hearth h, Map<String, Runnable> items) {
        Approval ready = pending();
        if (ready != null) items.put(a.getString(R.string.up_now, ready.version), () -> update(ready));
        if (h != null && h.admin()) items.put(a.getString(R.string.guard), this::review);
    }

    /** The answer of Android to Update.install. */
    @SuppressWarnings("deprecation")
    static boolean heard(Context c, Intent i) {
        if (!"installer".equals(i.getAction())) return false;
        int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION && ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        else if (s != PackageInstaller.STATUS_SUCCESS) { // the screen says it, and what can be done
            Vault.prefs(c).edit().putString("why", s == PackageInstaller.STATUS_FAILURE_ABORTED ? "" : "" + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)).commit();
            Update.asking = false;
            if (Radio.on != null) Radio.on.changed();
        }
        return true;
    }

    /** What is waiting about a new version. True if it has the screen now. */
    boolean ask(Hearth h) {
        if (a.prefs.getBoolean("resume", false) && a.getPackageManager().canRequestPackageInstalls()) { // back from Android's settings
            a.prefs.edit().remove("resume").apply();
            Approval next = pending();
            int version = a.prefs.getInt("resume.version", 0);
            if (next != null) update(next);
            else if (h.admin() && version > Vault.version(a)) tryFirst(version); // where we were
            else if (h.admin()) review();
            return true;
        }
        int trying = a.prefs.getInt("trying", 0);
        if (trying > Vault.version(a) && !Update.asking) {
            notInstalled(h, trying);
            return true;
        }
        if (!h.admin() && trying == Vault.version(a)) a.prefs.edit().remove("trying").apply();
        if (h.admin() && trying == Vault.version(a)) { // it has just been installed, and it works
            a.prefs.edit().remove("trying").apply();
            review();
            return true;
        }
        Approval ready = pending();
        long now = System.currentTimeMillis();
        if (ready != null && Math.abs(now - a.prefs.getLong("offered", 0)) > Keys.DAY) {
            a.prefs.edit().putLong("offered", now).apply();
            new AlertDialog.Builder(a).setTitle(a.getString(R.string.up_now, ready.version)).setMessage(R.string.up_ready)
                    .setNegativeButton(R.string.later, null).setPositiveButton(R.string.up_yes, (x, y) -> update(ready)).show();
            return true;
        }
        return false;
    }

    /** Android has not put the new version in place. It often says nothing, so we do. */
    private void notInstalled(Hearth h, int version) {
        String why = a.prefs.getString("why", "");
        a.prefs.edit().remove("trying").remove("why").apply();
        AlertDialog.Builder d = new AlertDialog.Builder(a).setTitle(a.getString(R.string.up_not, version)).setMessage(a.getString(R.string.up_not_help, Vault.version(a))
                + ("samsung".equalsIgnoreCase(Build.MANUFACTURER) ? "\n\n" + a.getString(R.string.up_samsung) : "") + (why.isEmpty() || why.equals("null") ? "" : "\n\n" + why))
                .setNegativeButton(R.string.later, null).setPositiveButton(R.string.up_again, (x, y) -> {
                    Approval next = pending();
                    if (next != null) update(next);
                    else if (h.admin()) tryFirst(version);
                });
        if (h.admin()) d.setNeutralButton(R.string.up_browser, (x, y) -> // Android compares the signature there too
                a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + Update.REPO + "/releases/download/v1." + version + "/Lumbre.apk"))));
        d.show();
    }

    /** The approved version, if it is newer than ours. */
    private Approval pending() {
        Approval best = null; // from an admin of any of our tribes
        if (Radio.on != null) for (Camp c : Radio.on.camps) {
            Approval b = c.hearth.approved();
            if (b != null && (best == null || b.version > best.version)) best = b;
        }
        return best != null && best.version > Vault.version(a) ? best : null;
    }

    private interface Slow {
        Runnable run() throws java.io.IOException;
    }

    /** Does something slow away from the screen, then shows the outcome if we are still here. */
    private void away(Slow job) {
        a.toast(R.string.up_wait);
        new Thread(() -> {
            Runnable then;
            try {
                then = job.run();
            } catch (java.io.IOException | RuntimeException e) {
                android.util.Log.w("lumbre", "update", e);
                then = () -> a.toast(R.string.up_failed);
            }
            Runnable last = then;
            a.runOnUiThread(() -> {
                if (!a.isFinishing() && !a.isDestroyed() && last != null) last.run();
            });
        }, "update").start();
    }

    private boolean mayInstall(int version) {
        if (a.getPackageManager().canRequestPackageInstalls()) return true;
        a.prefs.edit().putBoolean("resume", true).putInt("resume.version", version).commit(); // Android closes Lumbre when this is allowed: see ask
        a.toast(R.string.up_allow);
        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
        return false;
    }

    /** A member's update: the exact file an admin approved, or nothing. */
    private void update(Approval next) {
        if (mayInstall(next.version)) away(() -> {
            byte[] apk = Update.download(next.version);
            if (!Update.hash(apk).equals(next.hash)) return () -> a.tell(R.string.up_wrong);
            a.prefs.edit().putInt("trying", next.version).remove("why").commit();
            Update.install(a, apk);
            return null;
        });
    }

    /** The admin's desk: what changed, try it here first, then approve it for the family. */
    private void review() {
        away(() -> {
            Update u = Update.look();
            Approval mine = Update.installed(a);
            return () -> review(u, mine);
        });
    }

    private void review(Update u, Approval mine) {
        String trusted = a.prefs.getString("trusted", ""), newest = u.changes.isEmpty() ? "" : u.changes.get(0).id, published = u.knows(u.commit) ? u.commit : newest;
        StringBuilder s = new StringBuilder(a.getString(R.string.guard_here, mine.version, Approval.code(mine.hash)));
        if (u.latest > mine.version) s.append('\n').append(a.getString(R.string.guard_latest, u.latest));
        if (Radio.on != null) for (Tribe.Person p : Radio.on.hearth.others()) {
            int has = Radio.on.hearth.version(p.id);
            s.append('\n').append(has >= mine.version ? "\u2713 " : "\u25cb ").append(p.name).append(": ").append(has == 0 ? a.getString(R.string.guard_unknown) : "1." + has);
        }
        s.append("\n\n");
        boolean strange = !trusted.isEmpty() && !u.knows(trusted), any = false;
        if (strange) s.append(a.getString(R.string.guard_gap)).append("\n\n");
        boolean out = !u.knows(u.commit); // GitHub tells first what is written and not published yet
        StringBuilder soon = new StringBuilder();
        for (Update.Change c : u.changes) {
            if (c.id.equals(trusted)) break;
            out |= c.id.equals(u.commit);
            any |= out;
            strange |= c.strange;
            (out ? s : soon).append(c.strange ? "\u26a0 " : "\u2022 ").append(c.who).append(": ").append(c.what).append('\n');
        }
        if (any) s.append(a.getString(R.string.guard_ask));
        else if (soon.length() == 0) s.append(a.getString(R.string.guard_none));
        if (soon.length() > 0) s.append(any ? "\n\n" : "").append(a.getString(R.string.guard_soon)).append("\n\n").append(soon);
        boolean approved = Radio.on != null && mine.same(Radio.on.hearth.approved());
        AlertDialog.Builder d = new AlertDialog.Builder(a).setTitle(strange ? R.string.guard_strange : R.string.guard)
                .setMessage(s).setNegativeButton(R.string.guard_close, null);
        if (strange) d.setNeutralButton(R.string.guard_ours, (x, y) -> { // only after an unknown change: no installing until it is explained
            a.prefs.edit().putString("trusted", newest).apply();
            review(u, mine);
        });
        else if (u.latest > mine.version) d.setPositiveButton(R.string.guard_try, (x, y) -> tryFirst(u.latest));
        else if (!approved && u.latest == mine.version) d.setPositiveButton(R.string.guard_approve, (x, y) -> away(() -> {
            boolean same = Update.hash(Update.download(mine.version)).equals(mine.hash);
            return () -> {
                if (!same) a.tell(R.string.up_wrong);
                else if (Radio.on != null) {
                    a.prefs.edit().putString("trusted", published).apply(); // what comes later is to be looked at later
                    for (Camp c : Radio.on.camps) if (c.hearth.admin()) c.hearth.approve(mine);
                    a.toast(R.string.guard_done);
                }
            };
        }));
        else if (soon.length() > 0) d.setPositiveButton(R.string.guard_github, (x, y) -> a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/" + Update.REPO + "/actions/workflows/build.yml"))));
        d.show();
    }

    /** The admin compares the code with the one given outside GitHub, before anything is installed. */
    private void tryFirst(int version) {
        if (mayInstall(version)) away(() -> {
            byte[] apk = Update.download(version);
            String code = Approval.code(Update.hash(apk));
            return () -> new AlertDialog.Builder(a).setTitle(code).setMessage(R.string.guard_code)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.guard_try, (x, y) -> away(() -> {
                        a.prefs.edit().putInt("trying", version).remove("why").commit(); // then it asks about the others by itself
                        Update.install(a, apk);
                        return null;
                    })).show();
        });
    }

    /** Once a day, the phone of an admin looks for changes in the code and reports every one of them. */
    static void watch(Radio r) {
        SharedPreferences p = Vault.prefs(r);
        long now = System.currentTimeMillis();
        boolean admin = false;
        for (Camp c : r.camps) admin |= c.hearth.admin();
        if (!admin || !r.linked || Math.abs(now - p.getLong("looked", 0)) < Keys.DAY) return;
        p.edit().putLong("looked", now).apply();
        new Thread(() -> {
            try {
                report(r, Update.look());
            } catch (IOException | RuntimeException e) {
                p.edit().putLong("looked", now - Keys.DAY * 23 / 24).apply(); // try again in an hour
            }
        }, "watch").start();
    }

    private static void report(Radio r, Update u) {
        SharedPreferences p = Vault.prefs(r);
        String seen = p.getString("seen", "");
        if (u.changes.isEmpty() || seen.equals(u.changes.get(0).id)) return;
        p.edit().putString("seen", u.changes.get(0).id).apply();
        if (seen.isEmpty()) return; // first look: nothing to compare with
        StringBuilder s = new StringBuilder();
        boolean strange = false;
        if (!u.knows(seen)) strange = true; // too many to show, or somebody has rewritten the past
        for (Update.Change c : u.changes) {
            if (c.id.equals(seen)) break;
            strange |= c.strange;
            s.append(c.strange ? "\u26a0 " : "").append(c.who).append(": ").append(c.what).append('\n');
        }
        r.getSystemService(NotificationManager.class).notify(4, new Notification.Builder(r, "guard").setSmallIcon(R.drawable.fire)
                .setContentTitle(r.getString(strange ? R.string.guard_strange : R.string.guard_change)).setContentText(r.getString(R.string.guard_ask))
                .setStyle(new Notification.BigTextStyle().bigText(r.getString(R.string.guard_ask) + "\n" + s)).setAutoCancel(true)
                .setContentIntent(r.screen(7, "review")).build());
    }
}
