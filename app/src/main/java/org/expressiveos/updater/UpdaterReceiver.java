/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package org.expressiveos.updater;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.util.Log;

import androidx.preference.PreferenceManager;

import org.expressiveos.updater.controller.UpdaterService;
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils;
import org.expressiveos.updater.misc.Constants;
import org.expressiveos.updater.misc.Utils;
import org.expressiveos.updater.updatescheck.UpdatesCheckWorker;

public class UpdaterReceiver extends BroadcastReceiver {

    private static final String TAG = "UpdaterReceiver";

    public static final String ACTION_INSTALL_REBOOT =
            "org.expressiveos.updater.action.INSTALL_REBOOT";

    private static boolean isUpdateSuccessful(Context context) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);

        long buildTimestamp = DeviceInfoUtils.getBuildDateTimestamp();
        long lastBuildTimestamp = preferences.getLong(Constants.PREF_INSTALL_OLD_TIMESTAMP, -1);
        // We can't easily detect failed re-installations.
        boolean isReinstall = preferences.getBoolean(Constants.PREF_INSTALL_AGAIN, false);

        return isReinstall || buildTimestamp != lastBuildTimestamp;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        if (ACTION_INSTALL_REBOOT.equals(intent.getAction())) {
            PowerManager pm = context.getSystemService(PowerManager.class);
            if (pm != null) {
                pm.reboot(null);
            }
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            final PendingResult pendingResult = goAsync();
            final Context appContext = context.getApplicationContext();
            UpdatesCheckWorker.schedulePeriodicCheck(appContext, () -> {
                try {
                    Utils.removeUncryptFiles(Utils.getDownloadPath(appContext));
                    ((UpdaterApplication) appContext).getSystemUpdateInfoPublisher()
                            .publish();

                    SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(appContext);
                    String downloadId = pref.getString(Constants.PREF_NEEDS_REBOOT_ID, null);
                    pref.edit().remove(Constants.PREF_NEEDS_REBOOT_ID).apply();

                    if (downloadId != null && isUpdateSuccessful(appContext)) {
                        Intent cleanupIntent = new Intent(appContext, UpdaterService.class);
                        cleanupIntent.setAction(UpdaterService.ACTION_POST_REBOOT_CLEANUP);
                        cleanupIntent.putExtra(UpdaterService.EXTRA_DOWNLOAD_ID, downloadId);
                        try {
                            appContext.startService(cleanupIntent);
                        } catch (IllegalStateException e) {
                            Log.w(TAG, "Could not start post-reboot cleanup service", e);
                        }
                    }

                    if (!pref.getBoolean(Constants.PREF_INSTALL_NOTIFIED, false)
                            && !isUpdateSuccessful(appContext)) {
                        pref.edit().putBoolean(Constants.PREF_INSTALL_NOTIFIED, true).apply();
                        long installTimestamp = pref.getLong(Constants.PREF_INSTALL_NEW_TIMESTAMP, 0);
                        ((UpdaterApplication) appContext).getNotificationHelper()
                                .showUpdateFailedNotification(installTimestamp);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error handling BOOT_COMPLETED", e);
                } finally {
                    pendingResult.finish();
                }
            });
        }
    }
}
