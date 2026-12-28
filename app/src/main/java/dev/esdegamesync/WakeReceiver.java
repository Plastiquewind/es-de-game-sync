package dev.esdegamesync;

import android.content.*;

/** Starts the service after boot, an update of this app, or an uninstall. */
public class WakeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) { SyncService.start(c); }
}
