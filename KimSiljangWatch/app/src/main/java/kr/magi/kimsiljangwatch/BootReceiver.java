package kr.magi.kimsiljangwatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restores the watchdog after reboot or app update. Never touches other apps. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String a = intent == null ? null : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        // PLANNED_STOP only silences bot alerts; the watchdog itself always comes back.
        context.startForegroundService(new Intent(context, WatchService.class));
    }
}
