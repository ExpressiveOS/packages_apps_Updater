/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package org.expressiveos.updater.controller;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.ServiceSpecificException;
import android.os.UpdateEngine;
import android.os.UpdateEngineCallback;
import android.text.TextUtils;
import android.util.Log;

import java.util.concurrent.TimeUnit;

import androidx.preference.PreferenceManager;

import org.expressiveos.updater.UpdaterApplication;
import org.expressiveos.updater.data.Update;
import org.expressiveos.updater.data.UpdateStatus;
import org.expressiveos.updater.data.UserPreferencesRepository;
import org.expressiveos.updater.download.SingleRangeHttpFetcher;
import org.expressiveos.updater.misc.Constants;
import org.expressiveos.updater.misc.Utils;
import org.expressiveos.updater.util.InstallUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

class ABUpdateInstaller {

    private static final String TAG = "ABUpdateInstaller";

    private static final String PREF_INSTALLING_SUSPENDED_AB_ID = "installing_suspended_ab_id";

    private static ABUpdateInstaller sInstance = null;

    private final UpdaterController mUpdaterController;
    private final UserPreferencesRepository mUserPreferencesRepository;
    private final Context mContext;
    private volatile String mDownloadId;

    private final UpdateEngine mUpdateEngine;
    // Keeps the phone awake while update_engine installs: without it the device suspends when the
    // screen turns off and the installation stops until it is woken. Renewed on every progress
    // report, so the timeout only ends it if update_engine stops reporting.
    private final PowerManager.WakeLock mInstallWakeLock;
    private static final long INSTALL_WAKELOCK_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(20);
    private volatile boolean mBound;

    private boolean mFinalizing;
    private int mProgress;

    private final UpdateEngineCallback mUpdateEngineCallback = new UpdateEngineCallback() {

        @Override
        public void onStatusUpdate(int status, float percent) {
            String downloadId = mDownloadId;
            if (downloadId == null) {
                installationDone(false);
                return;
            }
            Update update = mUpdaterController.getUpdate(downloadId);
            if (update == null) {
                // We read the id from a preference, the update could no longer exist
                installationDone(status == UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT);
                return;
            }

            switch (status) {
                case UpdateEngine.UpdateStatusConstants.DOWNLOADING:
                case UpdateEngine.UpdateStatusConstants.FINALIZING: {
                    if (update.getStatus() != UpdateStatus.INSTALLING) {
                        update = update.withStatus(UpdateStatus.INSTALLING);
                        mUpdaterController.setUpdate(downloadId, update);
                        mUpdaterController.notifyUpdateChange(downloadId);
                    }
                    holdInstallWakeLock();
                    mProgress = Math.round(percent * 100);
                    mFinalizing = status == UpdateEngine.UpdateStatusConstants.FINALIZING;
                    update = update.toBuilder()
                            .setInstallProgress(mProgress)
                            .setFinalizing(mFinalizing)
                            .build();
                    mUpdaterController.setUpdate(downloadId, update);
                    mUpdaterController.notifyInstallProgress(downloadId);
                }
                break;

                case UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT: {
                    installationDone(true);
                    update = update.toBuilder()
                            .setInstallProgress(0)
                            .setStatus(UpdateStatus.UPDATED_NEED_REBOOT)
                            .build();
                    mUpdaterController.setUpdate(downloadId, update);
                    mUpdaterController.notifyUpdateChange(downloadId);
                }
                break;

                case UpdateEngine.UpdateStatusConstants.IDLE: {
                    // The service was restarted because we thought we were installing an
                    // update, but we aren't, so clear everything.
                    installationDone(false);
                }
                break;
            }
        }

        @Override
        public void onPayloadApplicationComplete(int errorCode) {
            if (errorCode != UpdateEngine.ErrorCodeConstants.SUCCESS) {
                String downloadId = mDownloadId;
                installationDone(false);
                if (downloadId == null) {
                    Log.e(TAG, "Payload application failed with code " + errorCode
                            + " but downloadId is null");
                    return;
                }
                mUpdaterController.setLastInstallErrorCode(downloadId, errorCode);
                Update update = mUpdaterController.getUpdate(downloadId);
                if (update != null) {
                    mUpdaterController.setUpdate(downloadId, update.toBuilder()
                            .setInstallProgress(0)
                            .setStatus(UpdateStatus.INSTALLATION_FAILED)
                            .build());
                    mUpdaterController.notifyUpdateChange(downloadId);
                }
            }
        }
    };

    static synchronized boolean isInstallingUpdate(Context context) {
        SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(context);
        return pref.getString(Constants.PREF_INSTALLING_AB_ID, null) != null;
    }

    static synchronized boolean isInstallingUpdate(Context context, String downloadId) {
        if (downloadId == null) {
            return false;
        }
        SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(context);
        return TextUtils.equals(pref.getString(Constants.PREF_INSTALLING_AB_ID, null), downloadId);
    }

    static synchronized boolean needsReboot(Context context) {
        SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(context);
        return pref.getString(Constants.PREF_NEEDS_REBOOT_ID, null) != null;
    }

    static synchronized boolean isInstallingUpdateSuspended(Context context) {
        SharedPreferences pref = PreferenceManager.getDefaultSharedPreferences(context);
        return pref.getString(ABUpdateInstaller.PREF_INSTALLING_SUSPENDED_AB_ID, null) != null;
    }

    static synchronized boolean isWaitingForReboot(Context context, String downloadId) {
        if (downloadId == null) {
            return false;
        }
        String waitingId = PreferenceManager.getDefaultSharedPreferences(context)
                .getString(Constants.PREF_NEEDS_REBOOT_ID, null);
        return TextUtils.equals(waitingId, downloadId);
    }

    private boolean shouldEnablePerformanceMode(boolean userPreferenceEnabled) {
        return ((UpdaterApplication) mContext).getBatteryMonitor()
                .getCurrentBatteryState().isAcCharging()
                || userPreferenceEnabled;
    }

    private void applyPerformanceMode(boolean userPreferenceEnabled) {
        try {
            mUpdateEngine.setPerformanceMode(shouldEnablePerformanceMode(userPreferenceEnabled));
        } catch (Throwable e) {
            Log.w(TAG, "Could not set performance mode", e);
        }
    }

    private ABUpdateInstaller(Context context, UpdaterController updaterController,
            UserPreferencesRepository userPreferencesRepository) {
        mUpdaterController = updaterController;
        mUserPreferencesRepository = userPreferencesRepository;
        mContext = context.getApplicationContext();
        mUpdateEngine = new UpdateEngine();
        mInstallWakeLock = mContext.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Updater:install");
        mInstallWakeLock.setReferenceCounted(false);
    }

    static synchronized ABUpdateInstaller getInstance(Context context,
            UpdaterController updaterController,
            UserPreferencesRepository userPreferencesRepository) {
        if (sInstance == null) {
            sInstance = new ABUpdateInstaller(context, updaterController,
                    userPreferencesRepository);
        }
        return sInstance;
    }

    private void markInstallFailed(String downloadId) {
        if (downloadId == null) {
            return;
        }
        Update update = mUpdaterController.getUpdate(downloadId);
        if (update != null) {
            mUpdaterController.setUpdate(downloadId,
                    update.withStatus(UpdateStatus.INSTALLATION_FAILED));
            mUpdaterController.notifyUpdateChange(downloadId);
        }
    }

    public void install(String downloadId) {
        if (downloadId == null) {
            Log.e(TAG, "install: downloadId is null");
            return;
        }
        if (isInstallingUpdate(mContext) || needsReboot(mContext)) {
            Log.e(TAG, "Already installing an update or waiting for reboot");
            return;
        }

        Update update = mUpdaterController.getUpdate(downloadId);
        if (update == null) {
            Log.e(TAG, "install: Update not found: " + downloadId);
            return;
        }

        mDownloadId = downloadId;
        File file = update.getFile();
        install(file, downloadId);
    }

    public void install(File file, String downloadId) {
        if (file == null || !file.exists()) {
            Log.e(TAG, "The given update doesn't exist");
            markInstallFailed(downloadId);
            return;
        }

        long offset;
        String[] headerKeyValuePairs;
        try {
            InstallUtils.validatePackageMetadata(file);
            try (ZipFile zipFile = new ZipFile(file)) {
                offset = Utils.getZipEntryOffset(zipFile, Constants.AB_PAYLOAD_BIN_PATH);
                ZipEntry payloadPropEntry = zipFile.getEntry(Constants.AB_PAYLOAD_PROPERTIES_PATH);
                if (payloadPropEntry == null) {
                    throw new IOException("Missing " + Constants.AB_PAYLOAD_PROPERTIES_PATH
                            + " in " + file);
                }
                try (InputStream is = zipFile.getInputStream(payloadPropEntry);
                     InputStreamReader isr = new InputStreamReader(is, StandardCharsets.UTF_8);
                     BufferedReader br = new BufferedReader(isr)) {
                    List<String> lines = new ArrayList<>();
                    for (String line; (line = br.readLine()) != null;) {
                        lines.add(line);
                    }
                    headerKeyValuePairs = lines.toArray(new String[0]);
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            Log.e(TAG, "Could not prepare " + file, e);
            markInstallFailed(downloadId);
            return;
        }

        String zipFileUri = "file://" + file.getAbsolutePath();
        applyUpdate(zipFileUri, offset, 0, headerKeyValuePairs);
    }

    public void installStreaming(String downloadId) {
        if (downloadId == null) {
            Log.e(TAG, "installStreaming: downloadId is null");
            return;
        }
        if (isInstallingUpdate(mContext) || needsReboot(mContext)) {
            Log.e(TAG, "Already installing an update or waiting for reboot");
            return;
        }

        Update update = mUpdaterController.getUpdate(downloadId);
        if (update == null || update.getDownloadUrl() == null || !update.hasPayloadFileRanges()) {
            Log.e(TAG, "Cannot stream update without valid metadata: " + downloadId);
            markInstallFailed(downloadId);
            return;
        }

        final String downloadUrl = update.getDownloadUrl();
        final long payloadOffset = update.getPayloadOffset();
        final long payloadSize = update.getPayloadSize();
        final long propsOffset = update.getPayloadPropertiesOffset();
        final long propsSize = update.getPayloadPropertiesSize();

        mDownloadId = downloadId;
        mUpdaterController.clearLastInstallErrorCode(downloadId);
        PreferenceManager.getDefaultSharedPreferences(mContext).edit()
                .putString(Constants.PREF_INSTALLING_AB_ID, downloadId)
                .apply();

        new Thread(() -> {
            try {
                String[] headerKeyValuePairs = fetchPayloadProperties(
                        downloadUrl, propsOffset, propsSize);
                applyUpdate(downloadUrl, payloadOffset, payloadSize, headerKeyValuePairs);
            } catch (Exception e) {
                Log.e(TAG, "Could not prepare streaming update", e);
                installationDone(false);
                if (e instanceof ServiceSpecificException) {
                    mUpdaterController.setLastInstallErrorCode(
                            downloadId, ((ServiceSpecificException) e).errorCode);
                }
                markInstallFailed(downloadId);
            }
        }, "UpdaterStreamingInstall").start();
    }

    private String[] fetchPayloadProperties(String downloadUrl, long offset, long size)
            throws IOException {
        SingleRangeHttpFetcher fetcher = new SingleRangeHttpFetcher(downloadUrl);
        byte[] data = fetcher.download(offset, size);
        return new String(data, StandardCharsets.UTF_8).split("\n");
    }

    private void applyUpdate(String url, long offset, long size,
            String[] headerKeyValuePairs) {
        String downloadId = mDownloadId;
        if (downloadId == null) {
            Log.e(TAG, "applyUpdate: downloadId is null");
            installationDone(false);
            return;
        }

        if (!mBound) {
            mBound = mUpdateEngine.bind(mUpdateEngineCallback);
            if (!mBound) {
                Log.e(TAG, "Could not bind");
                installationDone(false);
                markInstallFailed(downloadId);
                return;
            }
        }

        mUpdaterController.clearLastInstallErrorCode(downloadId);
        applyPerformanceMode(mUserPreferencesRepository.getAbPerfModeBlocking());

        PreferenceManager.getDefaultSharedPreferences(mContext).edit()
                .putString(Constants.PREF_INSTALLING_AB_ID, downloadId)
                .apply();

        holdInstallWakeLock();
        try {
            mUpdateEngine.applyPayload(url, offset, size, headerKeyValuePairs);
        } catch (ServiceSpecificException e) {
            if (e.errorCode == 66 /* kUpdateAlreadyInstalled */) {
                installationDone(true);
                Update update = mUpdaterController.getUpdate(downloadId);
                if (update != null) {
                    mUpdaterController.setUpdate(downloadId,
                            update.withStatus(UpdateStatus.UPDATED_NEED_REBOOT));
                    mUpdaterController.notifyUpdateChange(downloadId);
                }
                return;
            }
            installationDone(false);
            mUpdaterController.setLastInstallErrorCode(downloadId, e.errorCode);
            throw e;
        } catch (RuntimeException e) {
            installationDone(false);
            throw e;
        }

        Update update = mUpdaterController.getUpdate(downloadId);
        if (update != null) {
            mUpdaterController.setUpdate(downloadId,
                    update.withStatus(UpdateStatus.INSTALLING));
            mUpdaterController.notifyUpdateChange(downloadId);
        }
    }

    public void reconnect() {
        mUpdaterController.waitForInit();
        if (!isInstallingUpdate(mContext)) {
            Log.e(TAG, "reconnect: Not installing any update");
            return;
        }

        if (mBound) {
            return;
        }

        String downloadId = PreferenceManager.getDefaultSharedPreferences(mContext)
                .getString(Constants.PREF_INSTALLING_AB_ID, null);
        if (downloadId == null) {
            Log.e(TAG, "reconnect: Missing installing download id");
            return;
        }
        mDownloadId = downloadId;

        // We will get a status notification as soon as we are connected
        mBound = mUpdateEngine.bind(mUpdateEngineCallback);
        if (!mBound) {
            Log.e(TAG, "Could not bind");
            return;
        }

        applyPerformanceMode(mUserPreferencesRepository.getAbPerfModeBlocking());
        if (!isInstallingUpdateSuspended(mContext)) {
            holdInstallWakeLock();
        }
    }

    private void holdInstallWakeLock() {
        mInstallWakeLock.acquire(INSTALL_WAKELOCK_TIMEOUT_MS);
    }

    private void releaseInstallWakeLock() {
        if (mInstallWakeLock.isHeld()) {
            mInstallWakeLock.release();
        }
    }

    private void installationDone(boolean needsReboot) {
        releaseInstallWakeLock();
        String id = needsReboot ? mDownloadId : null;
        SharedPreferences.Editor editor = PreferenceManager.getDefaultSharedPreferences(mContext)
                .edit()
                .remove(Constants.PREF_INSTALLING_AB_ID)
                .remove(PREF_INSTALLING_SUSPENDED_AB_ID);
        if (id != null) {
            editor.putString(Constants.PREF_NEEDS_REBOOT_ID, id);
        } else {
            editor.remove(Constants.PREF_NEEDS_REBOOT_ID);
        }
        editor.apply();
    }

    public void cancel() {
        if (!isInstallingUpdate(mContext)) {
            Log.e(TAG, "cancel: Not installing any update");
            return;
        }

        if (!mBound) {
            Log.e(TAG, "Not connected to update engine");
            return;
        }

        try {
            mUpdateEngine.cancel();
        } catch (Exception e) {
            Log.w(TAG, "Error cancelling update engine", e);
        }
        String downloadId = mDownloadId;
        installationDone(false);

        if (downloadId != null) {
            Update update = mUpdaterController.getUpdate(downloadId);
            if (update != null) {
                mUpdaterController.setUpdate(downloadId,
                        update.withStatus(UpdateStatus.INSTALLATION_CANCELLED));
                mUpdaterController.notifyUpdateChange(downloadId);
            }
        }
    }

    public void suspend() {
        if (!isInstallingUpdate(mContext)) {
            Log.e(TAG, "suspend: Not installing any update");
            return;
        }

        if (!mBound) {
            Log.e(TAG, "Not connected to update engine");
            return;
        }

        try {
            mUpdateEngine.suspend();
        } catch (Exception e) {
            Log.e(TAG, "Error suspending update engine", e);
            return;
        }
        releaseInstallWakeLock();

        String downloadId = mDownloadId;
        if (downloadId != null) {
            Update update = mUpdaterController.getUpdate(downloadId);
            if (update != null) {
                mUpdaterController.setUpdate(downloadId,
                        update.withStatus(UpdateStatus.INSTALLATION_SUSPENDED));
                mUpdaterController.notifyUpdateChange(downloadId);
            }

            PreferenceManager.getDefaultSharedPreferences(mContext).edit()
                    .putString(PREF_INSTALLING_SUSPENDED_AB_ID, downloadId)
                    .apply();
        }
    }

    public void resume() {
        if (!isInstallingUpdateSuspended(mContext)) {
            Log.e(TAG, "resume: No update is suspended");
            return;
        }

        if (!mBound) {
            Log.e(TAG, "Not connected to update engine");
            return;
        }

        try {
            mUpdateEngine.resume();
        } catch (Exception e) {
            Log.e(TAG, "Error resuming update engine", e);
            return;
        }
        holdInstallWakeLock();

        String downloadId = mDownloadId;
        if (downloadId != null) {
            Update update = mUpdaterController.getUpdate(downloadId);
            if (update != null) {
                mUpdaterController.setUpdate(downloadId, update.toBuilder()
                        .setStatus(UpdateStatus.INSTALLING)
                        .setInstallProgress(mProgress)
                        .setFinalizing(mFinalizing)
                        .build());
                mUpdaterController.notifyUpdateChange(downloadId);
                mUpdaterController.notifyInstallProgress(downloadId);
            }
        }

        PreferenceManager.getDefaultSharedPreferences(mContext).edit()
                .remove(PREF_INSTALLING_SUSPENDED_AB_ID)
                .apply();
    }
}
