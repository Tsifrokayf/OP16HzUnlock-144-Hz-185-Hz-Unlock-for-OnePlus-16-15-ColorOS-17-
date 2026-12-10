package com.op16.hzunlock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootUpdateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
            || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
            || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
                GitHubUpdater.ensureHeadsUpChannel(context);
                GitHubUpdater.schedulePeriodicCheck(context);
                GitHubUpdater.scheduleBootOneShotCheck(context);
            }
            SfVsyncPatcher.ensureAppliedAsync(context);
        }
    }
}
