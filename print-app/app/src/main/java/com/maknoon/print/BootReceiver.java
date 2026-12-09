package com.maknoon.print;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the print service after the phone reboots, if it was on. */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (Settings.prefs(c).getBoolean("enabled", true)) {
            try { PrintService.start(c); } catch (Exception ignored) {}
        }
    }
}
