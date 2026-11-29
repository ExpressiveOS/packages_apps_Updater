/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-FileCopyrightText: 2026 ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */
package org.expressiveos.updater;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.lifecycle.ViewModelProvider;

import org.expressiveos.updater.controller.UpdaterController;
import org.expressiveos.updater.controller.UpdaterService;
import org.expressiveos.updater.data.Update;
import org.expressiveos.updater.util.StringUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class UpdatesActivity extends UpdatesScaffoldActivity {

    private static final String TAG = "UpdatesActivity";
    private static final String STATE_EXPORT_DOWNLOAD_ID = "state_export_download_id";
    private static final String STATE_EXPORT_FILE_PATH = "state_export_file_path";

    private UpdaterService mUpdaterService;
    private boolean mIsServiceBound = false;
    private BroadcastReceiver mBroadcastReceiver;

    private UpdatesViewModel mViewModel;

    private Update mToBeExported = null;
    private String mPendingExportDownloadId = null;
    private String mPendingExportFilePath = null;
    private boolean mPendingImportLaunch = false;

    private final ActivityResultLauncher<Intent> mExportUpdate = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == Activity.RESULT_OK) {
                    Intent intent = result.getData();
                    if (intent != null) {
                        Uri uri = intent.getData();
                        exportUpdate(uri);
                    }
                }
            });

    private final ActivityResultLauncher<Intent> mImportUpdate = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == Activity.RESULT_OK) {
                    Intent intent = result.getData();
                    if (intent != null && intent.getData() != null) {
                        startLocalImport(intent.getData());
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            mPendingExportDownloadId = savedInstanceState.getString(STATE_EXPORT_DOWNLOAD_ID);
            mPendingExportFilePath = savedInstanceState.getString(STATE_EXPORT_FILE_PATH);
        }
        setupCompose();

        mBroadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) {
                    return;
                }
                if (UpdaterService.ACTION_LOCAL_IMPORT_STATE.equals(intent.getAction())) {
                    syncImportStateFromService();
                    notifyControllerStateChanged();
                    return;
                }
                notifyControllerStateChanged();
                if (UpdaterController.ACTION_UPDATE_STATUS.equals(intent.getAction())) {
                    String downloadId = intent.getStringExtra(UpdaterController.EXTRA_DOWNLOAD_ID);
                    handleDownloadStatusChange(downloadId);
                }
            }
        };

        mViewModel = new ViewModelProvider(this).get(UpdatesViewModel.class);

        mViewModel.getUiStateLive().observe(this, state -> {
            if (mUpdaterService != null) {
                syncControllerUpdates(state.getUpdates());
            }
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mPendingExportDownloadId != null) {
            outState.putString(STATE_EXPORT_DOWNLOAD_ID, mPendingExportDownloadId);
        }
        if (mPendingExportFilePath != null) {
            outState.putString(STATE_EXPORT_FILE_PATH, mPendingExportFilePath);
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        Intent intent = new Intent(this, UpdaterService.class);
        startService(intent);
        mIsServiceBound = bindService(intent, mConnection, Context.BIND_AUTO_CREATE);

        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(UpdaterController.ACTION_UPDATE_STATUS);
        intentFilter.addAction(UpdaterController.ACTION_DOWNLOAD_PROGRESS);
        intentFilter.addAction(UpdaterController.ACTION_INSTALL_PROGRESS);
        intentFilter.addAction(UpdaterController.ACTION_UPDATE_REMOVED);
        intentFilter.addAction(UpdaterService.ACTION_LOCAL_IMPORT_STATE);
        registerReceiver(mBroadcastReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onStop() {
        unregisterReceiver(mBroadcastReceiver);
        if (mIsServiceBound) {
            try {
                unbindService(mConnection);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "UpdaterService connection already unbound", e);
            }
            mIsServiceBound = false;
        }
        setUpdaterController(null);
        mUpdaterService = null;
        super.onStop();
    }

    @Override
    public void onRefreshClick() {
        mViewModel.fetchUpdates();
    }

    @Override
    public void onLocalUpdateClick() {
        try {
            mImportUpdate.launch(UpdateImporter.createImportPickerIntent());
        } catch (ActivityNotFoundException e) {
            Log.e(TAG, "No document picker available for local update import", e);
            showSnackbarMessage(getString(R.string.local_update_import_failure));
        }
    }

    @Override
    public void onCancelLocalImport() {
        mPendingImportLaunch = false;
        if (mUpdaterService != null) {
            mUpdaterService.cancelLocalImport();
        } else {
            Intent intent = new Intent(this, UpdaterService.class);
            intent.setAction(UpdaterService.ACTION_IMPORT_CANCEL);
            startService(intent);
        }
    }

    private void startLocalImport(Uri uri) {
        mPendingImportLaunch = true;
        setImportDialogVisible(true);
        Intent intent = new Intent(this, UpdaterService.class);
        intent.setAction(UpdaterService.ACTION_IMPORT_LOCAL);
        intent.setData(uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startService(intent);
    }

    private void syncImportStateFromService() {
        if (mUpdaterService == null) {
            return;
        }
        boolean isImporting = mUpdaterService.isImportingLocalUpdate();
        UpdaterService.LocalImportResult result = mUpdaterService.consumePendingImportResult();
        if (isImporting || result != null) {
            mPendingImportLaunch = false;
        }
        setImportDialogVisible(isImporting || mPendingImportLaunch);
        if (result == null) {
            return;
        }
        switch (result.status) {
            case SUCCESS:
                if (result.update != null) {
                    showImportResultDialog(
                            getString(R.string.local_update_import_success_title),
                            getString(
                                    R.string.local_update_import_success_message,
                                    StringUtil.formatBuildDate(this, result.update.getTimestamp())),
                            false);
                }
                break;
            case FAILURE:
                showImportResultDialog(
                        getString(R.string.local_update_import),
                        getString(R.string.local_update_import_failure),
                        true);
                break;
            case CANCELLED:
                showSnackbarMessage(getString(R.string.local_update_import_cancelled));
                break;
        }
    }

    private final ServiceConnection mConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName className,
                IBinder service) {
            UpdaterService.LocalBinder binder = (UpdaterService.LocalBinder) service;
            mUpdaterService = binder.getService();
            setUpdaterController(mUpdaterService.getUpdaterController());
            syncControllerUpdates(
                    Objects.requireNonNull(mViewModel.getUiState().getValue()).getUpdates());
            syncImportStateFromService();
        }

        @Override
        public void onServiceDisconnected(ComponentName componentName) {
            setUpdaterController(null);
            mUpdaterService = null;
        }
    };

    private void syncControllerUpdates(List<Update> updates) {
        if (mUpdaterService == null) {
            return;
        }
        UpdaterController controller = mUpdaterService.getUpdaterController();
        List<String> onlineUpdateIds = new ArrayList<>();
        for (Update update : updates) {
            boolean availableOnline = !Update.LOCAL_ID.equals(update.getDownloadId());
            controller.addUpdate(update, availableOnline);
            if (availableOnline) {
                onlineUpdateIds.add(update.getDownloadId());
            }
        }

        controller.setUpdatesAvailableOnline(onlineUpdateIds, true);
    }

    private void handleDownloadStatusChange(String downloadId) {
        if (downloadId == null || mUpdaterService == null) {
            return;
        }

        UpdaterController controller = mUpdaterService.getUpdaterController();
        Update update = controller.getUpdate(downloadId);
        if (update == null) {
            return;
        }
        final boolean isLocal = Update.LOCAL_ID.equals(downloadId);
        switch (update.getStatus()) {
            case PAUSED_ERROR:
                if (!isLocal) {
                    showUpdateErrorBanner(
                            downloadId,
                            getString(R.string.download_paused_error_notification),
                            getString(R.string.snack_download_failed),
                            ErrorBannerRetryMode.RESUME_DOWNLOAD);
                    showSnackbarMessage(getString(R.string.snack_download_failed));
                }
                break;
            case VERIFICATION_FAILED:
                if (!isLocal) {
                    showUpdateErrorBanner(
                            downloadId,
                            getString(R.string.verification_failed_notification),
                            getString(R.string.snack_download_verification_failed),
                            ErrorBannerRetryMode.START_DOWNLOAD);
                    showSnackbarMessage(getString(R.string.snack_download_verification_failed));
                }
                break;
            case INSTALLATION_FAILED: {
                Integer errorCode = controller.getLastInstallErrorCode(downloadId);
                String message = errorCode != null
                        ? getString(R.string.installing_update_error_code, errorCode)
                        : getString(R.string.installing_update_error);
                showUpdateErrorBanner(
                        downloadId,
                        getString(R.string.update_failed_notification),
                        message,
                        ErrorBannerRetryMode.RETRY_INSTALL);
                showSnackbarMessage(message);
                break;
            }
            case VERIFIED:
                clearUpdateErrorBanner(downloadId);
                if (!isLocal) {
                    showSnackbarMessage(getString(R.string.snack_download_verified));
                }
                break;
            case STARTING:
            case DOWNLOADING:
            case INSTALLING:
            case UPDATED_NEED_REBOOT:
            case INSTALLATION_CANCELLED:
            case DELETED:
                clearUpdateErrorBanner(downloadId);
                break;
            default:
                break;
        }
    }

    @Override
    public void exportUpdate(Update update) {
        if (update == null || update.getFile() == null || !update.getFile().exists()) {
            Log.e(TAG, "Cannot export update: source file unavailable");
            showSnackbarMessage(getString(R.string.notification_export_fail));
            return;
        }
        mToBeExported = update;
        mPendingExportDownloadId = update.getDownloadId();
        mPendingExportFilePath = update.getFile().getAbsolutePath();

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, update.getName());

        try {
            mExportUpdate.launch(intent);
        } catch (ActivityNotFoundException e) {
            Log.e(TAG, "No document creator available for export", e);
            showSnackbarMessage(getString(R.string.notification_export_fail));
        }
    }

    private void exportUpdate(Uri uri) {
        if (uri == null) {
            return;
        }
        File sourceFile = mToBeExported != null ? mToBeExported.getFile() : null;
        if (sourceFile == null && mPendingExportDownloadId != null && mUpdaterService != null) {
            Update pending = mUpdaterService.getUpdaterController()
                    .getUpdate(mPendingExportDownloadId);
            if (pending != null) {
                sourceFile = pending.getFile();
            }
        }
        if (sourceFile == null && mPendingExportFilePath != null) {
            sourceFile = new File(mPendingExportFilePath);
        }
        mToBeExported = null;
        mPendingExportDownloadId = null;
        mPendingExportFilePath = null;

        if (sourceFile == null || !sourceFile.exists()) {
            Log.e(TAG, "Export aborted: source update file no longer exists");
            showSnackbarMessage(getString(R.string.notification_export_fail));
            return;
        }

        Intent intent = new Intent(this, ExportUpdateService.class);
        intent.setAction(ExportUpdateService.ACTION_START_EXPORTING);
        intent.setData(uri);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        intent.putExtra(ExportUpdateService.EXTRA_SOURCE_FILE, sourceFile);
        intent.putExtra(ExportUpdateService.EXTRA_DEST_URI, uri);
        startService(intent);
    }
}
