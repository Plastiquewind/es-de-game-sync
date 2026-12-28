package dev.esdegamesync;

import android.content.*;
import android.content.pm.PackageInstaller;

/** Hears from Android's installer how the update goes, and shows its question to the user. */
public class UpdateReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_SUCCESS) return;
        Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        else Updater.get(c).installFailed(status, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
    }
}
