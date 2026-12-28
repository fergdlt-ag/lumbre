package app.lumbre;

import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import java.util.Map;

/** The version of Google Play is renewed by Google Play, and Lumbre has no part in it: what an admin approves is for the version of GitHub. */
final class Updates {
    static final int NEWS = 0;

    Updates(MainActivity a) { }

    static void channels(Context c, NotificationManager nm) { }

    boolean obey(String what) {
        return what.equals("review") || what.equals("update");
    }

    boolean ready() {
        return false;
    }

    void menu(Hearth h, Map<String, Runnable> items) { }

    boolean ask(Hearth h) {
        return false;
    }

    static boolean heard(Context c, Intent i) {
        return false;
    }

    static void watch(Radio r) { }
}
