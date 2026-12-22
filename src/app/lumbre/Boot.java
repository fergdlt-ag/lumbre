package app.lumbre;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a restart or an update, goes back to waiting quietly, unless the person had switched Lumbre off. */
public final class Boot extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (Vault.load(c) != null && !Vault.prefs(c).getBoolean("off", false)) Radio.start(c);
    }
}
