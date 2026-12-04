package com.campusbin.alert;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/** Restarts background watching after the phone reboots. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        SharedPreferences p = context.getSharedPreferences(BinWatchService.PREFS, Context.MODE_PRIVATE);
        if (p.getBoolean("enabled", false) && !p.getString("prefix", "").isEmpty()) {
            BinWatchService.start(context);
        }
    }
}
