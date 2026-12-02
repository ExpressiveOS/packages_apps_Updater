/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package org.expressiveos.updater.controller;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.preference.PreferenceManager;

import org.expressiveos.updater.data.Update;
import org.expressiveos.updater.data.UpdateStatus;
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils;
import org.expressiveos.updater.misc.Constants;
import org.expressiveos.updater.misc.Utils;
import org.expressiveos.updater.util.FileUtils;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashSet;
import java.util.Set;

class UpdateInstaller {

    private static final String TAG = "UpdateInstaller";

    private static UpdateInstaller sInstance = null;
    private static String sInstallingUpdate = null;

    private Thread mPrepareUpdateThread;
    private volatile boolean mCanCancel;

    private final Context mContext;
    private final UpdaterController mUpdaterController;

    private UpdateInstaller(Context context, UpdaterController controller) {
        mContext = context.getApplicationContext();
        mUpdaterController = controller;
    }

    static synchronized UpdateInstaller getInstance(Context context,
            UpdaterController updaterController) {
        if (sInstance == null) {
            sInstance = new UpdateInstaller(context, updaterController);
        }
        return sInstance;
    }

    static synchronized boolean isInstalling() {
        return sInstallingUpdate != null;
    }

    static synchronized boolean isInstalling(String downloadId) {
        return sInstallingUpdate != null && sInstallingUpdate.equals(downloadId);
    }

    void install(String downloadId) {
        if (isInstalling()) {
            Log.e(TAG, "Already installing an update");
            return;
        }

        Update update = mUpdaterController.getUpdate(downloadId);
        if (update == null || update.getFile() == null) {
            Log.e(TAG, "Update or file not found for recovery install: " + downloadId);
            return;
        }
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(mContext);
        long buildTimestamp = DeviceInfoUtils.getBuildDateTimestamp();
        long lastBuildTimestamp = preferences.getLong(Constants.PREF_INSTALL_OLD_TIMESTAMP,
                buildTimestamp);
        boolean isReinstalling = buildTimestamp == lastBuildTimestamp;
        preferences.edit()
                .putLong(Constants.PREF_INSTALL_OLD_TIMESTAMP, buildTimestamp)
                .putLong(Constants.PREF_INSTALL_NEW_TIMESTAMP, update.getTimestamp())
                .putString(Constants.PREF_INSTALL_PACKAGE_PATH, update.getFile().getAbsolutePath())
                .putBoolean(Constants.PREF_INSTALL_AGAIN, isReinstalling)
                .putBoolean(Constants.PREF_INSTALL_NOTIFIED, false)
                .apply();

        if (Utils.isEncrypted(mContext, update.getFile())) {
            // uncrypt rewrites the file so that it can be read without mounting
            // the filesystem, so create a copy of it.
            prepareForUncryptAndInstall(update);
        } else {
            installPackage(update.getFile(), downloadId);
        }
    }

    private void installPackage(File update, String downloadId) {
        try {
            android.os.RecoverySystem.installPackage(mContext, update);
        } catch (IOException e) {
            Log.e(TAG, "Could not install update", e);
            Update current = mUpdaterController.getUpdate(downloadId);
            if (current != null) {
                mUpdaterController.setUpdate(downloadId,
                        current.withStatus(UpdateStatus.INSTALLATION_FAILED));
                mUpdaterController.notifyUpdateChange(downloadId);
            }
        }
    }

    private synchronized void prepareForUncryptAndInstall(Update update) {
        String uncryptFilePath = update.getFile().getAbsolutePath() + Constants.UNCRYPT_FILE_EXT;
        File uncryptFile = new File(uncryptFilePath);

        Runnable copyUpdateRunnable = new Runnable() {
            @Override
            public void run() {
                try {
                    mCanCancel = true;
                    FileUtils.copyFile(update.getFile(), uncryptFile);
                    try {
                        Set<PosixFilePermission> perms = new HashSet<>();
                        perms.add(PosixFilePermission.OWNER_READ);
                        perms.add(PosixFilePermission.OWNER_WRITE);
                        perms.add(PosixFilePermission.OTHERS_READ);
                        perms.add(PosixFilePermission.GROUP_READ);
                        Files.setPosixFilePermissions(uncryptFile.toPath(), perms);
                    } catch (IOException exception) {
                        Log.w(TAG, "Failed to set POSIX permissions on " + uncryptFile, exception);
                    }

                    mCanCancel = false;
                    if (Thread.currentThread().isInterrupted()) {
                        Update current = mUpdaterController.getUpdate(update.getDownloadId());
                        if (current != null) {
                            mUpdaterController.setUpdate(update.getDownloadId(), current.toBuilder()
                                    .setStatus(UpdateStatus.INSTALLATION_CANCELLED)
                                    .setInstallProgress(0).build());
                        }
                        //noinspection ResultOfMethodCallIgnored
                        uncryptFile.delete();
                    } else {
                        installPackage(uncryptFile, update.getDownloadId());
                    }
                } catch (IOException e) {
                    Log.e(TAG, "Could not copy update", e);
                    //noinspection ResultOfMethodCallIgnored
                    uncryptFile.delete();
                    Update current = mUpdaterController.getUpdate(update.getDownloadId());
                    if (current != null) {
                        mUpdaterController.setUpdate(update.getDownloadId(),
                                current.withStatus(UpdateStatus.INSTALLATION_FAILED));
                    }
                } finally {
                    synchronized (UpdateInstaller.this) {
                        mCanCancel = false;
                        mPrepareUpdateThread = null;
                        sInstallingUpdate = null;
                    }
                    mUpdaterController.notifyUpdateChange(update.getDownloadId());
                }
            }
        };

        mPrepareUpdateThread = new Thread(copyUpdateRunnable);
        mPrepareUpdateThread.start();
        sInstallingUpdate = update.getDownloadId();
        mCanCancel = false;

        Update current = mUpdaterController.getUpdate(update.getDownloadId());
        if (current != null) {
            mUpdaterController.setUpdate(update.getDownloadId(),
                    current.withStatus(UpdateStatus.INSTALLING));
            mUpdaterController.notifyUpdateChange(update.getDownloadId());
        }
    }

    public synchronized void cancel() {
        if (!mCanCancel || mPrepareUpdateThread == null) {
            Log.d(TAG, "Nothing to cancel");
            return;
        }
        mPrepareUpdateThread.interrupt();
    }
}
