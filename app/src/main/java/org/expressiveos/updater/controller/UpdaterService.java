/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package org.expressiveos.updater.controller;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ServiceSpecificException;
import android.text.format.Formatter;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import org.expressiveos.updater.R;
import org.expressiveos.updater.UpdateImporter;
import org.expressiveos.updater.UpdaterApplication;
import org.expressiveos.updater.UpdaterReceiver;
import org.expressiveos.updater.UpdatesActivity;
import org.expressiveos.updater.data.Update;
import org.expressiveos.updater.data.UpdateStatus;
import org.expressiveos.updater.data.UserPreferencesRepository;
import org.expressiveos.updater.notifications.NotificationHelper;
import org.expressiveos.updater.util.BatteryMonitor;
import org.expressiveos.updater.util.InstallUtils;
import org.expressiveos.updater.util.OtaMetadataParser;
import org.expressiveos.updater.util.RootApps;
import org.expressiveos.updater.util.StringUtil;

import java.text.NumberFormat;
import java.time.format.FormatStyle;
import java.util.concurrent.atomic.AtomicInteger;

public class UpdaterService extends Service {

    private static final String TAG = "UpdaterService";

    public static final String ACTION_DOWNLOAD_CONTROL = "action_download_control";
    public static final String EXTRA_DOWNLOAD_ID = "extra_download_id";
    public static final String EXTRA_DOWNLOAD_CONTROL = "extra_download_control";
    public static final String ACTION_INSTALL_UPDATE = "action_install_update";
    public static final String ACTION_INSTALL_STOP = "action_install_stop";

    public static final String ACTION_INSTALL_SUSPEND = "action_install_suspend";
    public static final String ACTION_INSTALL_RESUME = "action_install_resume";

    public static final String ACTION_POST_REBOOT_CLEANUP = "action_post_reboot_cleanup";
    public static final String ACTION_IMPORT_LOCAL = "action_import_local";
    public static final String ACTION_IMPORT_CANCEL = "action_import_cancel";
    public static final String ACTION_LOCAL_IMPORT_STATE =
            "org.expressiveos.updater.action.LOCAL_IMPORT_STATE";

    public static final int DOWNLOAD_RESUME = 0;
    public static final int DOWNLOAD_PAUSE = 1;
    public static final int DOWNLOAD_CANCEL = 2;

    private static final int NOTIFICATION_ID = 10;
    private static final int IMPORT_NOTIFICATION_ID = 11;

    public static final class LocalImportResult {
        public enum Status {
            SUCCESS,
            FAILURE,
            CANCELLED
        }

        public final Status status;
        @Nullable
        public final Update update;

        public LocalImportResult(Status status, @Nullable Update update) {
            this.status = status;
            this.update = update;
        }
    }

    private final IBinder mBinder = new LocalBinder();
    private volatile boolean mHasClients;
    private final AtomicInteger mPendingCleanups = new AtomicInteger(0);

    private BroadcastReceiver mBroadcastReceiver;
    private NotificationCompat.Builder mNotificationBuilder;
    private NotificationManager mNotificationManager;
    private NotificationCompat.BigTextStyle mNotificationStyle;

    private UpdaterController mUpdaterController;
    private UserPreferencesRepository mUserPreferencesRepository;
    private BatteryMonitor.ObservationHandle mBatteryObservation;

    private final Object mImportLock = new Object();
    private UpdateImporter mUpdateImporter;
    private boolean mIsImportingLocal = false;
    private boolean mImportUsingForeground = false;
    @Nullable
    private LocalImportResult mPendingImportResult = null;

    @Override
    public void onCreate() {
        super.onCreate();

        UpdaterApplication application = (UpdaterApplication) getApplication();
        mUserPreferencesRepository = application.getUserPreferencesRepository();
        mUpdaterController = UpdaterController.getInstance(this);
        mBatteryObservation = application.getBatteryMonitor().observeWhileActive();

        mNotificationManager = getSystemService(NotificationManager.class);
        mNotificationBuilder = new NotificationCompat.Builder(this,
                NotificationHelper.CHANNEL_ONGOING);
        mNotificationBuilder.setSmallIcon(R.drawable.ic_notification);
        mNotificationBuilder.setShowWhen(false);
        mNotificationStyle = new NotificationCompat.BigTextStyle();
        mNotificationBuilder.setStyle(mNotificationStyle);

        Intent notificationIntent = new Intent(this, UpdatesActivity.class);
        PendingIntent intent = PendingIntent.getActivity(this, 0, notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        mNotificationBuilder.setContentIntent(intent);

        mBroadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) {
                    return;
                }
                String downloadId = intent.getStringExtra(UpdaterController.EXTRA_DOWNLOAD_ID);
                if (UpdaterController.ACTION_UPDATE_STATUS.equals(intent.getAction())) {
                    Update update = mUpdaterController.getUpdate(downloadId);
                    if (update == null) {
                        Log.w(TAG, "Ignoring status broadcast for unknown update: " + downloadId);
                        return;
                    }
                    setNotificationTitle(update);
                    Bundle extras = new Bundle();
                    extras.putString(UpdaterController.EXTRA_DOWNLOAD_ID, downloadId);
                    mNotificationBuilder.setExtras(extras);
                    handleUpdateStatusChange(update);
                } else if (UpdaterController.ACTION_DOWNLOAD_PROGRESS.equals(intent.getAction())) {
                    Update update = mUpdaterController.getUpdate(downloadId);
                    if (update == null) {
                        return;
                    }
                    handleDownloadProgressChange(update);
                } else if (UpdaterController.ACTION_INSTALL_PROGRESS.equals(intent.getAction())) {
                    Update update = mUpdaterController.getUpdate(downloadId);
                    if (update == null) {
                        return;
                    }
                    setNotificationTitle(update);
                    handleInstallProgress(update);
                } else if (UpdaterController.ACTION_UPDATE_REMOVED.equals(intent.getAction())) {
                    final boolean isLocalUpdate = Update.LOCAL_ID.equals(downloadId);
                    Bundle extras = mNotificationBuilder.getExtras();
                    if (!isLocalUpdate && downloadId != null && extras != null && downloadId.equals(
                            extras.getString(UpdaterController.EXTRA_DOWNLOAD_ID))) {
                        mNotificationBuilder.setExtras(null);
                        mNotificationManager.cancel(NOTIFICATION_ID);
                    }
                }
            }
        };
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(UpdaterController.ACTION_DOWNLOAD_PROGRESS);
        intentFilter.addAction(UpdaterController.ACTION_INSTALL_PROGRESS);
        intentFilter.addAction(UpdaterController.ACTION_UPDATE_STATUS);
        intentFilter.addAction(UpdaterController.ACTION_UPDATE_REMOVED);
        registerReceiver(mBroadcastReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onDestroy() {
        cancelLocalImport();
        if (mBatteryObservation != null) {
            mBatteryObservation.close();
            mBatteryObservation = null;
        }
        unregisterReceiver(mBroadcastReceiver);
        super.onDestroy();
    }

    public class LocalBinder extends Binder {
        public UpdaterService getService() {
            return UpdaterService.this;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        mHasClients = true;
        return mBinder;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        mHasClients = false;
        tryStopSelf();
        return false;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "Starting service");

        if (intent == null || intent.getAction() == null) {
            if (ABUpdateInstaller.isInstallingUpdate(this)) {
                // The service is being restarted.
                mUpdaterController.waitForInit();
                ABUpdateInstaller installer = ABUpdateInstaller.getInstance(this,
                        mUpdaterController, mUserPreferencesRepository);
                installer.reconnect();
            }
        } else if (ACTION_POST_REBOOT_CLEANUP.equals(intent.getAction())) {
            final String downloadId = intent.getStringExtra(EXTRA_DOWNLOAD_ID);
            mPendingCleanups.incrementAndGet();
            new Thread(() -> {
                try {
                    mUpdaterController.waitForInit();
                    handlePostRebootCleanup(downloadId);
                } catch (Exception e) {
                    Log.e(TAG, "Post-reboot cleanup failed for " + downloadId, e);
                } finally {
                    mPendingCleanups.decrementAndGet();
                    tryStopSelf();
                }
            }, "PostRebootCleanup").start();
        } else if (ACTION_DOWNLOAD_CONTROL.equals(intent.getAction())) {
            String downloadId = intent.getStringExtra(EXTRA_DOWNLOAD_ID);
            int action = intent.getIntExtra(EXTRA_DOWNLOAD_CONTROL, -1);
            if (action == DOWNLOAD_RESUME) {
                mUpdaterController.resumeDownload(downloadId);
            } else if (action == DOWNLOAD_PAUSE) {
                mUpdaterController.pauseDownload(downloadId);
            } else if (action == DOWNLOAD_CANCEL) {
                mUpdaterController.cancelDownload(downloadId);
            } else {
                Log.e(TAG, "Unknown download action: " + action);
                tryStopSelf();
            }
        } else if (ACTION_INSTALL_UPDATE.equals(intent.getAction())) {
            String downloadId = intent.getStringExtra(EXTRA_DOWNLOAD_ID);
            Update update = mUpdaterController.getUpdate(downloadId);
            if (update == null) {
                mUpdaterController.waitForInit();
                update = mUpdaterController.getUpdate(downloadId);
            }
            if (update == null) {
                Log.e(TAG, "Update not found: " + downloadId);
                tryStopSelf();
                return START_NOT_STICKY;
            }
            if (!InstallUtils.canInstall(update)) {
                Log.e(TAG, "Update blocked: " + downloadId);
                tryStopSelf();
                return START_NOT_STICKY;
            }
            boolean canStreamUpdate = InstallUtils.canStreamUpdate(update,
                    mUserPreferencesRepository.getStreamUpdatesBlocking());
            if (!canStreamUpdate && !update.getStatus().hasVerifiedPackage()) {
                Log.e(TAG, "Cannot install unverified update: " + update.getDownloadId());
                tryStopSelf();
                return START_NOT_STICKY;
            }
            try {
                if (!canStreamUpdate && (update.getFile() == null || !update.getFile().exists())) {
                    throw new IllegalStateException("Update file missing for " + downloadId);
                }
                if (canStreamUpdate || new OtaMetadataParser(update.getFile()).isABUpdate()) {
                    ABUpdateInstaller installer = ABUpdateInstaller.getInstance(this,
                            mUpdaterController, mUserPreferencesRepository);
                    if (canStreamUpdate) {
                        installer.installStreaming(downloadId);
                    } else {
                        installer.install(downloadId);
                    }
                } else {
                    UpdateInstaller installer = UpdateInstaller.getInstance(this,
                            mUpdaterController);
                    installer.install(downloadId);
                }
            } catch (Exception e) {
                Log.e(TAG, "Could not install update", e);
                if (e instanceof ServiceSpecificException) {
                    mUpdaterController.setLastInstallErrorCode(
                            downloadId, ((ServiceSpecificException) e).errorCode);
                }
                Update failedUpdate = mUpdaterController.getUpdate(downloadId);
                if (failedUpdate != null) {
                    mUpdaterController.setUpdate(downloadId,
                            failedUpdate.withStatus(UpdateStatus.INSTALLATION_FAILED));
                    mUpdaterController.notifyUpdateChange(downloadId);
                }
            }
        } else if (ACTION_INSTALL_STOP.equals(intent.getAction())) {
            if (UpdateInstaller.isInstalling()) {
                UpdateInstaller installer = UpdateInstaller.getInstance(this,
                        mUpdaterController);
                installer.cancel();
            } else if (ABUpdateInstaller.isInstallingUpdate(this)) {
                ABUpdateInstaller installer = ABUpdateInstaller.getInstance(this,
                        mUpdaterController, mUserPreferencesRepository);
                installer.reconnect();
                installer.cancel();
            }
        } else if (ACTION_INSTALL_SUSPEND.equals(intent.getAction())) {
            if (ABUpdateInstaller.isInstallingUpdate(this)) {
                ABUpdateInstaller installer = ABUpdateInstaller.getInstance(this,
                        mUpdaterController, mUserPreferencesRepository);
                installer.reconnect();
                installer.suspend();
            }
        } else if (ACTION_INSTALL_RESUME.equals(intent.getAction())) {
            if (ABUpdateInstaller.isInstallingUpdateSuspended(this)) {
                ABUpdateInstaller installer = ABUpdateInstaller.getInstance(this,
                        mUpdaterController, mUserPreferencesRepository);
                installer.reconnect();
                installer.resume();
            }
        } else if (ACTION_IMPORT_LOCAL.equals(intent.getAction())) {
            Uri uri = intent.getData();
            if (uri != null) {
                startLocalImport(uri);
            }
        } else if (ACTION_IMPORT_CANCEL.equals(intent.getAction())) {
            cancelLocalImport();
        } else {
            Log.e(TAG, "Unknown action: " + intent.getAction());
            tryStopSelf();
        }
        return ABUpdateInstaller.isInstallingUpdate(this) ? START_STICKY : START_NOT_STICKY;
    }

    public UpdaterController getUpdaterController() {
        return mUpdaterController;
    }

    public boolean isImportingLocalUpdate() {
        synchronized (mImportLock) {
            return mIsImportingLocal || (mUpdateImporter != null && mUpdateImporter.isImporting());
        }
    }

    @Nullable
    public LocalImportResult consumePendingImportResult() {
        synchronized (mImportLock) {
            LocalImportResult result = mPendingImportResult;
            mPendingImportResult = null;
            return result;
        }
    }

    public void startLocalImport(Uri uri) {
        synchronized (mImportLock) {
            if (mIsImportingLocal || (mUpdateImporter != null && mUpdateImporter.isImporting())) {
                Log.w(TAG, "Local update import already in progress");
                return;
            }
            mUpdateImporter = new UpdateImporter(this, new UpdateImporter.Callbacks() {
                @Override
                public void onImportStarted() {
                    handleLocalImportStarted();
                }

                @Override
                public void onImportCompleted(Update update) {
                    handleLocalImportCompleted(update);
                }

                @Override
                public void onImportCancelled() {
                    handleLocalImportCancelled();
                }
            });
            mUpdateImporter.startImport(uri);
        }
    }

    public void cancelLocalImport() {
        UpdateImporter importer;
        synchronized (mImportLock) {
            importer = mUpdateImporter;
        }
        if (importer != null) {
            importer.stopImport();
        }
    }

    private void handleLocalImportStarted() {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this,
                NotificationHelper.CHANNEL_ONGOING)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.local_update_import))
                .setContentText(getString(R.string.local_update_import_progress))
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setAutoCancel(false)
                .setShowWhen(false)
                .addAction(
                        android.R.drawable.ic_delete,
                        getString(android.R.string.cancel),
                        getCancelImportPendingIntent());

        Intent notificationIntent = new Intent(this, UpdatesActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 1, notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        builder.setContentIntent(contentIntent);

        synchronized (mImportLock) {
            mIsImportingLocal = true;
            mPendingImportResult = null;
            boolean alreadyForeground = mUpdaterController.hasActiveDownloads()
                    || mUpdaterController.isInstallingUpdate();
            if (!alreadyForeground) {
                startForeground(IMPORT_NOTIFICATION_ID, builder.build(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                mImportUsingForeground = true;
            } else {
                mNotificationManager.notify(IMPORT_NOTIFICATION_ID, builder.build());
                mImportUsingForeground = false;
            }
        }
        notifyLocalImportStateChanged();
    }

    private void handleLocalImportCompleted(@Nullable Update update) {
        synchronized (mImportLock) {
            mIsImportingLocal = false;
            mPendingImportResult = new LocalImportResult(
                    update != null ? LocalImportResult.Status.SUCCESS
                            : LocalImportResult.Status.FAILURE,
                    update);
        }
        finishLocalImportNotification();
        if (update != null) {
            mUpdaterController.notifyUpdateChange(update.getDownloadId());
        }
        notifyLocalImportStateChanged();
        tryStopSelf();
    }

    private void handleLocalImportCancelled() {
        synchronized (mImportLock) {
            mIsImportingLocal = false;
            mPendingImportResult = new LocalImportResult(
                    LocalImportResult.Status.CANCELLED, null);
        }
        finishLocalImportNotification();
        notifyLocalImportStateChanged();
        tryStopSelf();
    }

    private void finishLocalImportNotification() {
        mNotificationManager.cancel(IMPORT_NOTIFICATION_ID);
        synchronized (mImportLock) {
            if (mImportUsingForeground) {
                mImportUsingForeground = false;
                if (!mUpdaterController.hasActiveDownloads()
                        && !mUpdaterController.isInstallingUpdate()) {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                }
            }
        }
    }

    private void notifyLocalImportStateChanged() {
        Intent intent = new Intent(ACTION_LOCAL_IMPORT_STATE);
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
    }

    private PendingIntent getCancelImportPendingIntent() {
        final Intent intent = new Intent(this, UpdaterService.class);
        intent.setAction(ACTION_IMPORT_CANCEL);
        return PendingIntent.getService(this, IMPORT_NOTIFICATION_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void tryStopSelf() {
        if (!mHasClients && !mUpdaterController.hasActiveDownloads() &&
                !mUpdaterController.isInstallingUpdate() && !isImportingLocalUpdate() &&
                mPendingCleanups.get() == 0) {
            Log.d(TAG, "Service no longer needed, stopping");
            stopSelf();
        }
    }

    private void handleUpdateStatusChange(Update update) {
        switch (update.getStatus()) {
            case DELETED: {
                stopForeground(STOP_FOREGROUND_DETACH);
                mNotificationBuilder.setOngoing(false);
                mNotificationManager.cancel(NOTIFICATION_ID);
                tryStopSelf();
                break;
            }
            case STARTING: {
                mNotificationBuilder.mActions.clear();
                mNotificationBuilder.setProgress(0, 0, true);
                mNotificationStyle.setSummaryText(null);
                String text = getString(R.string.download_starting_notification);
                mNotificationStyle.bigText(text);
                mNotificationBuilder.setStyle(mNotificationStyle);
                mNotificationBuilder.setSmallIcon(android.R.drawable.stat_sys_download);
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(true);
                mNotificationBuilder.setAutoCancel(false);
                startForeground(NOTIFICATION_ID, mNotificationBuilder.build(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                break;
            }
            case DOWNLOADING: {
                mNotificationBuilder.mActions.clear();
                String text = getString(R.string.downloading_notification);
                mNotificationStyle.bigText(text);
                mNotificationBuilder.setStyle(mNotificationStyle);
                mNotificationBuilder.setSmallIcon(android.R.drawable.stat_sys_download);
                mNotificationBuilder.addAction(android.R.drawable.ic_media_pause,
                        getString(R.string.action_pause),
                        getPausePendingIntent(update.getDownloadId()));
                mNotificationBuilder.addAction(android.R.drawable.ic_delete,
                        getString(android.R.string.cancel),
                        getCancelPendingIntent(update.getDownloadId()));
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(true);
                mNotificationBuilder.setAutoCancel(false);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                break;
            }
            case PAUSED: {
                stopForeground(STOP_FOREGROUND_DETACH);
                // In case we pause before the first progress update
                mNotificationBuilder.setProgress(100, update.getProgress(), false);
                mNotificationBuilder.mActions.clear();
                String text = getString(R.string.download_paused_notification);
                mNotificationStyle.bigText(text);
                mNotificationBuilder.setStyle(mNotificationStyle);
                mNotificationBuilder.setSmallIcon(R.drawable.ic_pause);
                mNotificationBuilder.addAction(android.R.drawable.ic_media_play,
                        getString(R.string.action_resume),
                        getResumePendingIntent(update.getDownloadId()));
                mNotificationBuilder.addAction(android.R.drawable.ic_delete,
                        getString(android.R.string.cancel),
                        getCancelPendingIntent(update.getDownloadId()));
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(false);
                mNotificationBuilder.setAutoCancel(false);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                tryStopSelf();
                break;
            }
            case PAUSED_ERROR: {
                stopForeground(STOP_FOREGROUND_DETACH);
                int progress = update.getProgress();
                // In case we pause before the first progress update
                mNotificationBuilder.setProgress(progress > 0 ? 100 : 0, progress, false);
                mNotificationBuilder.mActions.clear();
                String text = getString(R.string.download_paused_error_notification);
                mNotificationStyle.bigText(text);
                mNotificationBuilder.setStyle(mNotificationStyle);
                mNotificationBuilder.setSmallIcon(android.R.drawable.stat_sys_warning);
                mNotificationBuilder.addAction(android.R.drawable.ic_media_play,
                        getString(R.string.action_resume),
                        getResumePendingIntent(update.getDownloadId()));
                mNotificationBuilder.addAction(android.R.drawable.ic_delete,
                        getString(android.R.string.cancel),
                        getCancelPendingIntent(update.getDownloadId()));
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(false);
                mNotificationBuilder.setAutoCancel(false);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                tryStopSelf();
                break;
            }
            case VERIFYING: {
                mNotificationBuilder.setProgress(0, 0, true);
                mNotificationStyle.setSummaryText(null);
                mNotificationBuilder.setStyle(mNotificationStyle);
                mNotificationBuilder.setSmallIcon(R.drawable.ic_notification);
                mNotificationBuilder.mActions.clear();
                String text = getString(R.string.verifying_download_notification);
                mNotificationStyle.bigText(text);
                mNotificationBuilder.setTicker(text);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                break;
            }
            case VERIFIED: {
                stopForeground(STOP_FOREGROUND_DETACH);
                mNotificationBuilder.mActions.clear();
                mNotificationBuilder.setStyle(null);
                mNotificationBuilder.setSmallIcon(R.drawable.ic_notification);
                mNotificationBuilder.setProgress(0, 0, false);
                String text = getString(R.string.download_completed_notification);
                mNotificationBuilder.setContentText(text);
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(false);
                mNotificationBuilder.setAutoCancel(true);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                tryStopSelf();
                break;
            }
            case VERIFICATION_FAILED: {
                stopForeground(STOP_FOREGROUND_DETACH);
                mNotificationBuilder.mActions.clear();
                mNotificationBuilder.setStyle(null);
                mNotificationBuilder.setSmallIcon(android.R.drawable.stat_sys_warning);
                mNotificationBuilder.setProgress(0, 0, false);
                String text = getString(R.string.verification_failed_notification);
                mNotificationBuilder.setContentText(text);
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(false);
                mNotificationBuilder.setAutoCancel(true);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                tryStopSelf();
                break;
            }
            case INSTALLING: {
                mNotificationBuilder.mActions.clear();
                mNotificationBuilder.setStyle(mNotificationStyle);
                mNotificationBuilder.setSmallIcon(R.drawable.ic_notification);
                mNotificationBuilder.setProgress(0, 0, false);
                mNotificationStyle.setSummaryText(null);
                String text = UpdateInstaller.isInstalling() ?
                        getString(R.string.dialog_prepare_zip_message) :
                        getString(R.string.installing_update);
                mNotificationStyle.bigText(text);
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(true);
                mNotificationBuilder.setAutoCancel(false);
                startForeground(NOTIFICATION_ID, mNotificationBuilder.build(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                break;
            }
            case UPDATED_NEED_REBOOT: {
                stopForeground(STOP_FOREGROUND_DETACH);
                mNotificationBuilder.mActions.clear();
                mNotificationBuilder.setStyle(null);
                mNotificationBuilder.setSmallIcon(R.drawable.ic_notification);
                mNotificationBuilder.setProgress(0, 0, false);
                String text = getString(R.string.installing_update_finished);
                mNotificationBuilder.setContentText(text);
                // A rooted phone keeps root only if its root app roots the updated slot before
                // the reboot (RootApps): say so, and offer the app beside Reboot
                RootApps.RootApp rootApp = RootApps.find(this);
                if (rootApp != null) {
                    String rootText = getString(R.string.keep_root_notification,
                            rootApp.getLabel());
                    mNotificationBuilder.setContentText(rootText);
                    mNotificationBuilder.setStyle(
                            new NotificationCompat.BigTextStyle().bigText(rootText));
                    mNotificationBuilder.addAction(R.drawable.ic_notification,
                            getString(R.string.keep_root_open_app, rootApp.getLabel()),
                            PendingIntent.getActivity(this, 0, rootApp.getLaunchIntent(),
                                    PendingIntent.FLAG_UPDATE_CURRENT
                                            | PendingIntent.FLAG_IMMUTABLE));
                }
                mNotificationBuilder.addAction(R.drawable.ic_notification,
                        getString(R.string.reboot),
                        getRebootPendingIntent());
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(false);
                mNotificationBuilder.setAutoCancel(true);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());

                tryStopSelf();
                break;
            }
            case INSTALLATION_FAILED: {
                stopForeground(STOP_FOREGROUND_DETACH);
                mNotificationBuilder.mActions.clear();
                mNotificationBuilder.setStyle(null);
                mNotificationBuilder.setSmallIcon(android.R.drawable.stat_sys_warning);
                mNotificationBuilder.setProgress(0, 0, false);
                String text = getString(R.string.installing_update_error);
                mNotificationBuilder.setContentText(text);
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(false);
                mNotificationBuilder.setAutoCancel(true);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                tryStopSelf();
                break;
            }
            case INSTALLATION_CANCELLED: {
                stopForeground(STOP_FOREGROUND_REMOVE);
                tryStopSelf();
                break;
            }
            case INSTALLATION_SUSPENDED: {
                stopForeground(STOP_FOREGROUND_DETACH);
                // In case we pause before the first progress update
                mNotificationBuilder.setProgress(100, update.getProgress(), false);
                mNotificationBuilder.mActions.clear();
                String text = getString(R.string.installation_suspended_notification);
                mNotificationStyle.bigText(text);
                mNotificationBuilder.setStyle(mNotificationStyle);
                mNotificationBuilder.setSmallIcon(R.drawable.ic_pause);
                mNotificationBuilder.setTicker(text);
                mNotificationBuilder.setOngoing(true);
                mNotificationBuilder.setAutoCancel(false);
                mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
                tryStopSelf();
                break;
            }
        }
    }

    private void handleDownloadProgressChange(Update update) {
        int progress = update.getProgress();
        mNotificationBuilder.setProgress(100, progress, false);

        String percent = NumberFormat.getPercentInstance().format(progress / 100.f);
        mNotificationStyle.setSummaryText(percent);

        setNotificationTitle(update);

        String speed = Formatter.formatFileSize(this, update.getSpeed());
        CharSequence eta = StringUtil.formatETA(this, update.getEta() * 1000);
        mNotificationStyle.bigText(
                getString(R.string.text_download_speed, eta, speed));

        mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
    }

    private void handleInstallProgress(Update update) {
        setNotificationTitle(update);
        int progress = update.getInstallProgress();
        mNotificationBuilder.setProgress(100, progress, false);
        String percent = NumberFormat.getPercentInstance().format(progress / 100.f);
        mNotificationStyle.setSummaryText(percent);
        boolean notAB = UpdateInstaller.isInstalling();
        mNotificationStyle.bigText(notAB ? getString(R.string.dialog_prepare_zip_message) :
                update.isFinalizing() ?
                        getString(R.string.finalizing_package) :
                        getString(R.string.preparing_ota_first_boot));
        mNotificationManager.notify(NOTIFICATION_ID, mNotificationBuilder.build());
    }

    private void setNotificationTitle(Update update) {
        String buildDate = StringUtil.getDateLocalizedUTC(this,
                FormatStyle.MEDIUM, update.getTimestamp());
        String buildInfo = getString(R.string.list_build_version_date,
                update.getVersion(), buildDate);
        mNotificationStyle.setBigContentTitle(buildInfo);
        mNotificationBuilder.setContentTitle(buildInfo);
    }

    private PendingIntent getResumePendingIntent(String downloadId) {
        final Intent intent = new Intent(this, UpdaterService.class);
        intent.setAction(ACTION_DOWNLOAD_CONTROL);
        intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId);
        intent.putExtra(EXTRA_DOWNLOAD_CONTROL, DOWNLOAD_RESUME);
        int requestCode = downloadId != null ? downloadId.hashCode() : 0;
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent getPausePendingIntent(String downloadId) {
        final Intent intent = new Intent(this, UpdaterService.class);
        intent.setAction(ACTION_DOWNLOAD_CONTROL);
        intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId);
        intent.putExtra(EXTRA_DOWNLOAD_CONTROL, DOWNLOAD_PAUSE);
        int requestCode = (downloadId != null ? downloadId.hashCode() : 0) + 1;
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent getCancelPendingIntent(String downloadId) {
        final Intent intent = new Intent(this, UpdaterService.class);
        intent.setAction(ACTION_DOWNLOAD_CONTROL);
        intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId);
        intent.putExtra(EXTRA_DOWNLOAD_CONTROL, DOWNLOAD_CANCEL);
        int requestCode = (downloadId != null ? downloadId.hashCode() : 0) + 2;
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent getRebootPendingIntent() {
        final Intent intent = new Intent(this, UpdaterReceiver.class);
        intent.setAction(UpdaterReceiver.ACTION_INSTALL_REBOOT);
        return PendingIntent.getBroadcast(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void handlePostRebootCleanup(String downloadId) {
        if (downloadId == null) {
            return;
        }

        Update update = mUpdaterController.getUpdate(downloadId);
        if (update == null) {
            Log.w(TAG, "Update not found during post-reboot cleanup: " + downloadId);
            return;
        }

        Log.d(TAG, "Post-reboot cleanup for: " + downloadId);

        boolean deleteUpdate = mUserPreferencesRepository.getAutoDeleteBlocking();

        // Always delete local updates
        boolean isLocal = Update.LOCAL_ID.equals(downloadId);
        if (deleteUpdate || isLocal) {
            mUpdaterController.deleteUpdate(downloadId);
        }
    }
}
