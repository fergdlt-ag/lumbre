package app.lumbre;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** Android's calls: the phone restarted, Lumbre was updated, or an update needs the person's yes. Closed to other apps. */
public final class Boot extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context c, Intent i) {
        if ("installer".equals(i.getAction())) {
            int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (s == PackageInstaller.STATUS_PENDING_USER_ACTION && ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            else if (s != PackageInstaller.STATUS_SUCCESS) { // the screen says it, and what can be done
                Vault.prefs(c).edit().putString("why", s == PackageInstaller.STATUS_FAILURE_ABORTED ? "" : "" + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)).commit();
                Update.asking = false;
                if (Radio.on != null) Radio.on.changed();
            }
            return;
        }
        // Goes back to waiting quietly, unless the person had switched Lumbre off.
        if (Vault.any(c) && !Vault.prefs(c).getBoolean("off", false)) Radio.start(c);
    }
}
