package app.lumbre;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Android's calls: the phone restarted, Lumbre was updated, or an update needs the person's yes. Closed to other apps. */
public final class Boot extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (Updates.heard(c, i)) return;
        // Goes back to waiting quietly, unless the person had switched Lumbre off.
        if (Vault.any(c) && !Vault.prefs(c).getBoolean("off", false)) Radio.start(c);
    }
}
