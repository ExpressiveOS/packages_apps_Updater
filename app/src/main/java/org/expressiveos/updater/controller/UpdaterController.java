/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package org.expressiveos.updater.controller;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import org.expressiveos.updater.UpdaterApplication;
import org.expressiveos.updater.data.Update;
import org.expressiveos.updater.data.UpdateStatus;
import org.expressiveos.updater.data.UserPreferencesRepository;
import org.expressiveos.updater.data.source.local.UpdatesDatabase;
import org.expressiveos.updater.data.source.local.UpdatesLocalDataSource;
import org.expressiveos.updater.download.DownloadClient;
import org.expressiveos.updater.misc.Utils;
import org.expressiveos.updater.util.InstallUtils;
import org.expressiveos.updater.util.SystemUpdateInfoPublisher;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class UpdaterController {

    public static final String ACTION_DOWNLOAD_PROGRESS = "action_download_progress";
    public static final String ACTION_INSTALL_PROGRESS = "action_install_progress";
    public static final String ACTION_UPDATE_REMOVED = "action_update_removed";
    public static final String ACTION_UPDATE_STATUS = "action_update_status_change";
    public static final String EXTRA_DOWNLOAD_ID = "extra_download_id";

    private final String TAG = "UpdaterController";

    private static UpdaterController sUpdaterController;

    private static final int MAX_REPORT_INTERVAL_MS = 1000;
    private static final long WAKELOCK_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(30);
    private static final long WAKELOCK_RENEWAL_INTERVAL_MS = TimeUnit.MINUTES.toMillis(15);
    private static final long INIT_WAIT_TIMEOUT_SECONDS = 10L;
    private static final int SHA256_HEX_LENGTH = 64;
    private static final int HASH_BUFFER_BYTES = 64 * 1024;

    private final Context mContext;
    private final UpdatesLocalDataSource mUpdatesLocalDataSource;
    private final SystemUpdateInfoPublisher mSystemUpdateInfoPublisher;

    private final PowerManager.WakeLock mWakeLock;
    private volatile long mLastWakeLockRenewTime = 0L;

    private final File mDownloadRoot;

    private final AtomicInteger mActiveDownloads = new AtomicInteger(0);
    private final Set<String> mVerifyingUpdates = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> mInstallErrorCodes = new ConcurrentHashMap<>();
    private final CountDownLatch mInitLatch = new CountDownLatch(1);

    public static synchronized UpdaterController getInstance(Context context) {
        if (sUpdaterController == null) {
            UpdaterApplication application = (UpdaterApplication) context.getApplicationContext();
            sUpdaterController = new UpdaterController(context,
                    application.getUserPreferencesRepository(),
                    application.getSystemUpdateInfoPublisher());
        }
        return sUpdaterController;
    }

    public static synchronized UpdaterController peekInstance() {
        return sUpdaterController;
    }

    private UpdaterController(Context context, UserPreferencesRepository userPreferencesRepository,
            SystemUpdateInfoPublisher systemUpdateInfoPublisher) {
        mContext = context.getApplicationContext();
        mUpdatesLocalDataSource =
                new UpdatesLocalDataSource(UpdatesDatabase.getInstance(mContext).updateDao());
        mSystemUpdateInfoPublisher = systemUpdateInfoPublisher;
        mDownloadRoot = Utils.getDownloadPath(mContext);
        PowerManager powerManager = mContext.getSystemService(PowerManager.class);
        mWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Updater:wakelock");
        mWakeLock.setReferenceCounted(false);

        new Thread(() -> {
            try {
                Utils.cleanupDownloadsDir(mContext, userPreferencesRepository);
                for (Update update : mUpdatesLocalDataSource.getUpdates()) {
                    addUpdate(update, false);
                }
                mSystemUpdateInfoPublisher.publish();
            } catch (Exception e) {
                Log.e(TAG, "Failed to initialize updates from database", e);
            } finally {
                mInitLatch.countDown();
            }
        }, "UpdaterControllerInit").start();
    }

    public void waitForInit() {
        try {
            if (!mInitLatch.await(INIT_WAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                Log.w(TAG, "Timed out waiting for Room updates initialization");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Log.w(TAG, "Interrupted while waiting for Room updates initialization", e);
        }
    }

    private static class DownloadEntry {
        Update mUpdate;
        volatile DownloadClient mDownloadClient;

        private DownloadEntry(Update update) {
            mUpdate = update;
        }
    }

    private final Map<String, DownloadEntry> mDownloads = new ConcurrentHashMap<>();

    void notifyUpdateChange(String downloadId) {
        Intent intent = new Intent();
        intent.setAction(ACTION_UPDATE_STATUS);
        intent.setPackage(mContext.getPackageName());
        intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId);
        mContext.sendBroadcast(intent);
        mSystemUpdateInfoPublisher.publish();
    }

    void notifyUpdateDelete(String downloadId) {
        Intent intent = new Intent();
        intent.setAction(ACTION_UPDATE_REMOVED);
        intent.setPackage(mContext.getPackageName());
        intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId);
        mContext.sendBroadcast(intent);
        mSystemUpdateInfoPublisher.publish();
    }

    void notifyDownloadProgress(String downloadId) {
        Intent intent = new Intent();
        intent.setAction(ACTION_DOWNLOAD_PROGRESS);
        intent.setPackage(mContext.getPackageName());
        intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId);
        mContext.sendBroadcast(intent);
    }

    void notifyInstallProgress(String downloadId) {
        Intent intent = new Intent();
        intent.setAction(ACTION_INSTALL_PROGRESS);
        intent.setPackage(mContext.getPackageName());
        intent.putExtra(EXTRA_DOWNLOAD_ID, downloadId);
        mContext.sendBroadcast(intent);
    }

    public void setLastInstallErrorCode(String downloadId, int errorCode) {
        if (downloadId != null) {
            mInstallErrorCodes.put(downloadId, errorCode);
        }
    }

    @Nullable
    public Integer getLastInstallErrorCode(String downloadId) {
        return downloadId != null ? mInstallErrorCodes.get(downloadId) : null;
    }

    public void clearLastInstallErrorCode(String downloadId) {
        if (downloadId != null) {
            mInstallErrorCodes.remove(downloadId);
        }
    }

    private void acquireWakelock() {
        synchronized (mWakeLock) {
            mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
            mLastWakeLockRenewTime = SystemClock.elapsedRealtime();
        }
    }

    private void renewWakelockIfNeeded() {
        long now = SystemClock.elapsedRealtime();
        if (now - mLastWakeLockRenewTime >= WAKELOCK_RENEWAL_INTERVAL_MS) {
            synchronized (mWakeLock) {
                if (hasActiveDownloads()
                        && now - mLastWakeLockRenewTime >= WAKELOCK_RENEWAL_INTERVAL_MS) {
                    mWakeLock.acquire(WAKELOCK_TIMEOUT_MS);
                    mLastWakeLockRenewTime = now;
                }
            }
        }
    }

    private void tryReleaseWakelock() {
        synchronized (mWakeLock) {
            if (!hasActiveDownloads() && mWakeLock.isHeld()) {
                mWakeLock.release();
            }
        }
    }

    private void addDownloadClient(DownloadEntry entry, DownloadClient downloadClient) {
        synchronized (entry) {
            if (entry.mDownloadClient != null) {
                return;
            }
            entry.mDownloadClient = downloadClient;
            mActiveDownloads.incrementAndGet();
        }
    }

    private void removeDownloadClient(DownloadEntry entry) {
        synchronized (entry) {
            if (entry.mDownloadClient == null) {
                return;
            }
            entry.mDownloadClient = null;
            mActiveDownloads.updateAndGet(v -> Math.max(0, v - 1));
        }
    }

    private DownloadClient.DownloadCallback getDownloadCallback(final String downloadId) {
        return new DownloadClient.DownloadCallback() {

            @Override
            public void onResponse(DownloadClient.Headers headers) {
                final DownloadEntry entry = mDownloads.get(downloadId);
                if (entry == null) {
                    return;
                }
                final Update newUpdate;
                synchronized (entry) {
                    final Update update = entry.mUpdate;
                    Update.Builder builder = update.toBuilder();
                    String contentLength = headers.get("Content-Length");
                    if (contentLength != null) {
                        try {
                            long size = Long.parseLong(contentLength);
                            if (update.getFileSize() < size) {
                                builder.setFileSize(size);
                            }
                        } catch (NumberFormatException e) {
                            Log.e(TAG, "Could not get content-length");
                        }
                    }
                    builder.setStatus(UpdateStatus.DOWNLOADING);
                    newUpdate = builder.build();
                    entry.mUpdate = newUpdate;
                }
                new Thread(() -> mUpdatesLocalDataSource.addUpdate(newUpdate)).start();
                notifyUpdateChange(downloadId);
            }

            @Override
            public void onSuccess() {
                Log.d(TAG, "Download complete");
                DownloadEntry entry = mDownloads.get(downloadId);
                if (entry != null) {
                    synchronized (entry) {
                        entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.VERIFYING);
                    }
                    removeDownloadClient(entry);
                    verifyUpdateAsync(downloadId);
                    notifyUpdateChange(downloadId);
                    tryReleaseWakelock();
                }
            }

            @Override
            public void onFailure(boolean cancelled) {
                if (cancelled) {
                    Log.d(TAG, "Download cancelled");
                    // Already notified
                } else {
                    DownloadEntry entry = mDownloads.get(downloadId);
                    if (entry != null) {
                        Log.e(TAG, "Download failed");
                        removeDownloadClient(entry);
                        synchronized (entry) {
                            entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.PAUSED_ERROR);
                        }
                        notifyUpdateChange(downloadId);
                    }
                }
                tryReleaseWakelock();
            }
        };
    }

    private DownloadClient.ProgressListener getProgressListener(final String downloadId) {
        return new DownloadClient.ProgressListener() {
            private long mLastUpdate = 0;
            private int mProgress = 0;

            @Override
            public void update(long bytesRead, long contentLength, long speed, long eta) {
                DownloadEntry entry = mDownloads.get(downloadId);
                if (entry == null) {
                    return;
                }
                Update update;
                synchronized (entry) {
                    update = entry.mUpdate;
                }
                if (contentLength <= 0) {
                    if (update.getFileSize() <= 0) {
                        return;
                    } else {
                        contentLength = update.getFileSize();
                    }
                }
                if (contentLength <= 0) {
                    return;
                }
                renewWakelockIfNeeded();
                final long now = SystemClock.elapsedRealtime();
                int progress = Math.round(bytesRead * 100f / contentLength);
                if (progress != mProgress || now - mLastUpdate > MAX_REPORT_INTERVAL_MS) {
                    mProgress = progress;
                    mLastUpdate = now;
                    synchronized (entry) {
                        entry.mUpdate = entry.mUpdate.toBuilder()
                                .setProgress(progress)
                                .setEta(eta)
                                .setSpeed(speed)
                                .build();
                    }
                    notifyDownloadProgress(downloadId);
                }
            }
        };
    }

    @SuppressLint("SetWorldReadable")
    private void verifyUpdateAsync(final String downloadId) {
        mVerifyingUpdates.add(downloadId);
        new Thread(() -> {
            try {
                DownloadEntry entry = mDownloads.get(downloadId);
                if (entry != null) {
                    Update update;
                    synchronized (entry) {
                        update = entry.mUpdate;
                    }
                    File file = update.getFile();
                    if (file != null && file.exists() && verifyPackage(update, file)) {
                        file.setReadable(true, false);
                        synchronized (entry) {
                            entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.VERIFIED);
                        }
                        mUpdatesLocalDataSource.changeStatus(downloadId, UpdateStatus.VERIFIED);
                    } else {
                        mUpdatesLocalDataSource.removeUpdate(downloadId);
                        synchronized (entry) {
                            entry.mUpdate = entry.mUpdate.toBuilder()
                                    .setProgress(0)
                                    .setStatus(UpdateStatus.VERIFICATION_FAILED)
                                    .build();
                        }
                    }
                    mVerifyingUpdates.remove(downloadId);
                    notifyUpdateChange(downloadId);
                }
            } finally {
                mVerifyingUpdates.remove(downloadId);
            }
        }, "UpdaterVerify").start();
    }

    private static boolean isSha256Hex(@Nullable String value) {
        if (value == null || value.length() != SHA256_HEX_LENGTH) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    private static String computeSha256Hex(File file) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[HASH_BUFFER_BYTES];
        try (FileInputStream fis = new FileInputStream(file)) {
            int read;
            while ((read = fis.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
        }
        byte[] hash = digest.digest();
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private boolean verifyPackage(Update update, File file) {
        if (file == null) {
            Log.e(TAG, "Verification failed: file is null");
            return false;
        }
        try {
            String expectedSha256 = update.getDownloadId();
            if (isSha256Hex(expectedSha256)) {
                String actualSha256 = computeSha256Hex(file);
                if (!expectedSha256.equalsIgnoreCase(actualSha256)) {
                    throw new IOException("SHA-256 mismatch: expected " + expectedSha256
                            + ", got " + actualSha256);
                }
            }
            android.os.RecoverySystem.verifyPackage(file, null, null);
            InstallUtils.validatePackageMetadata(file);
            Log.i(TAG, "Verification successful");
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Verification failed", e);
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            } else {
                // The download was probably stopped. Exit silently
                Log.e(TAG, "Error while verifying the file", e);
            }
            return false;
        }
    }

    public void setUpdatesAvailableOnline(List<String> downloadIds, boolean purgeList) {
        List<String> toRemove = new ArrayList<>();
        for (DownloadEntry entry : mDownloads.values()) {
            synchronized (entry) {
                boolean online = downloadIds.contains(entry.mUpdate.getDownloadId());
                entry.mUpdate = entry.mUpdate.withAvailableOnline(online);
                if (!online && purgeList &&
                        entry.mUpdate.getStatus().getPersistentStatus() == 0) {
                    toRemove.add(entry.mUpdate.getDownloadId());
                }
            }
        }
        for (String downloadId : toRemove) {
            Log.d(TAG, downloadId + " no longer available online, removing");
            mDownloads.remove(downloadId);
            mInstallErrorCodes.remove(downloadId);
            notifyUpdateDelete(downloadId);
        }
    }

    public boolean addUpdate(Update update) {
        return addUpdate(update, true);
    }

    public void addLocalUpdate(Update update) {
        Update localUpdate = update.withAvailableOnline(false);
        mDownloads.put(localUpdate.getDownloadId(), new DownloadEntry(localUpdate));
        mUpdatesLocalDataSource.addUpdate(localUpdate);
    }

    public boolean addUpdate(final Update updateInfo, boolean availableOnline) {
        Log.d(TAG, "Adding download: " + updateInfo.getDownloadId());
        if (mDownloads.containsKey(updateInfo.getDownloadId())) {
            Log.d(TAG, "Download (" + updateInfo.getDownloadId() + ") already added");
            DownloadEntry entry = mDownloads.get(updateInfo.getDownloadId());
            if (entry != null) {
                synchronized (entry) {
                    entry.mUpdate = entry.mUpdate.toBuilder()
                            .setAvailableOnline(availableOnline && entry.mUpdate.isAvailableOnline())
                            .setBaseTimestamp(updateInfo.getBaseTimestamp())
                            .setDownloadUrl(updateInfo.getDownloadUrl())
                            .setOsPatchLevel(updateInfo.getOsPatchLevel())
                            .setOsSdkLevel(updateInfo.getOsSdkLevel())
                            .setPayloadMetadataOffset(updateInfo.getPayloadMetadataOffset())
                            .setPayloadMetadataSize(updateInfo.getPayloadMetadataSize())
                            .setPayloadOffset(updateInfo.getPayloadOffset())
                            .setPayloadSize(updateInfo.getPayloadSize())
                            .setPayloadPropertiesOffset(updateInfo.getPayloadPropertiesOffset())
                            .setPayloadPropertiesSize(updateInfo.getPayloadPropertiesSize())
                            .build();
                }
            }
            return false;
        }
        Update.Builder builder = updateInfo.toBuilder();
        if (updateInfo.getStatus().hasVerifiedPackage()) {
            boolean isLocallyValid = true;
            if (updateInfo.getFile() == null || !updateInfo.getFile().exists()) {
                isLocallyValid = false;
                builder.setStatus(UpdateStatus.UPDATE_AVAILABLE);
                builder.setProgress(0);
            }

            if (!isLocallyValid && !availableOnline) {
                deleteUpdateAsync(updateInfo);
                Log.d(TAG, updateInfo.getDownloadId() + " had an invalid status and is not online");
                return false;
            }
        } else if (updateInfo.getStatus() == UpdateStatus.PAUSED ||
                updateInfo.getStatus() == UpdateStatus.PAUSED_ERROR) {
            boolean isLocallyValid = true;
            if (updateInfo.getFile() == null || !updateInfo.getFile().exists()) {
                isLocallyValid = false;
                builder.setStatus(UpdateStatus.UPDATE_AVAILABLE);
                builder.setProgress(0);
            } else if (updateInfo.getFileSize() > 0) {
                builder.setStatus(UpdateStatus.PAUSED);
                int progress = Math.round(
                        updateInfo.getFile().length() * 100f / updateInfo.getFileSize());
                builder.setProgress(progress);
            }

            if (!isLocallyValid && !availableOnline) {
                deleteUpdateAsync(updateInfo);
                Log.d(TAG, updateInfo.getDownloadId() + " had an invalid status and is not online");
                return false;
            }
        }
        builder.setAvailableOnline(availableOnline);
        mDownloads.put(updateInfo.getDownloadId(), new DownloadEntry(builder.build()));
        return true;
    }

    public void startDownload(String downloadId) {
        Log.d(TAG, "Starting " + downloadId);
        if (downloadId == null || !mDownloads.containsKey(downloadId) || isDownloading(downloadId)) {
            return;
        }
        pauseActiveDownloads();
        DownloadEntry entry = mDownloads.get(downloadId);
        if (entry == null) {
            Log.e(TAG, "Could not get download entry");
            return;
        }
        Update update;
        synchronized (entry) {
            update = entry.mUpdate;
        }
        File destination = new File(mDownloadRoot, update.getName());
        if (destination.exists()) {
            destination = Utils.appendSequentialNumber(destination);
            Log.d(TAG, "Changing name with " + destination.getName());
        }
        synchronized (entry) {
            entry.mUpdate = update.withFile(destination);
            update = entry.mUpdate;
        }
        DownloadClient downloadClient;
        try {
            downloadClient = new DownloadClient.Builder()
                    .setUrl(update.getDownloadUrl())
                    .setDestination(update.getFile())
                    .setDownloadCallback(getDownloadCallback(downloadId))
                    .setProgressListener(getProgressListener(downloadId))
                    .setUseDuplicateLinks(true)
                    .build();
        } catch (IOException | IllegalStateException exception) {
            Log.e(TAG, "Could not build download client", exception);
            synchronized (entry) {
                entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.PAUSED_ERROR);
            }
            notifyUpdateChange(downloadId);
            return;
        }
        addDownloadClient(entry, downloadClient);
        synchronized (entry) {
            entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.STARTING);
        }
        notifyUpdateChange(downloadId);
        acquireWakelock();
        downloadClient.start();
    }

    public void resumeDownload(String downloadId) {
        Log.d(TAG, "Resuming " + downloadId);
        if (downloadId == null || !mDownloads.containsKey(downloadId) || isDownloading(downloadId)) {
            return;
        }
        pauseActiveDownloads();
        DownloadEntry entry = mDownloads.get(downloadId);
        if (entry == null) {
            Log.e(TAG, "Could not get download entry");
            return;
        }
        Update update;
        synchronized (entry) {
            update = entry.mUpdate;
        }
        File file = update.getFile();
        if (file == null || !file.exists()) {
            Log.e(TAG, "The destination file of " + downloadId + " doesn't exist, can't resume");
            synchronized (entry) {
                entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.PAUSED_ERROR);
            }
            notifyUpdateChange(downloadId);
            return;
        }
        if (isFullyDownloaded(update)) {
            Log.d(TAG, "File already downloaded, starting verification");
            synchronized (entry) {
                entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.VERIFYING);
            }
            verifyUpdateAsync(downloadId);
            notifyUpdateChange(downloadId);
        } else {
            DownloadClient downloadClient;
            try {
                downloadClient = new DownloadClient.Builder()
                        .setUrl(update.getDownloadUrl())
                        .setDestination(update.getFile())
                        .setDownloadCallback(getDownloadCallback(downloadId))
                        .setProgressListener(getProgressListener(downloadId))
                        .setUseDuplicateLinks(true)
                        .build();
            } catch (IOException | IllegalStateException exception) {
                Log.e(TAG, "Could not build download client", exception);
                synchronized (entry) {
                    entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.PAUSED_ERROR);
                }
                notifyUpdateChange(downloadId);
                return;
            }
            addDownloadClient(entry, downloadClient);
            synchronized (entry) {
                entry.mUpdate = entry.mUpdate.withStatus(UpdateStatus.STARTING);
            }
            notifyUpdateChange(downloadId);
            acquireWakelock();
            downloadClient.resume();
        }
    }

    public void pauseDownload(String downloadId) {
        Log.d(TAG, "Pausing " + downloadId);
        if (downloadId == null || !isDownloading(downloadId)) {
            return;
        }

        DownloadEntry entry = mDownloads.get(downloadId);
        if (entry != null) {
            DownloadClient client;
            synchronized (entry) {
                client = entry.mDownloadClient;
            }
            if (client != null) {
                client.cancel();
                removeDownloadClient(entry);
            }
            synchronized (entry) {
                entry.mUpdate = entry.mUpdate.toBuilder()
                        .setStatus(UpdateStatus.PAUSED)
                        .setEta(0)
                        .setSpeed(0)
                        .build();
            }
            notifyUpdateChange(downloadId);
            tryReleaseWakelock();
        }
    }

    private void deleteUpdateAsync(final Update update) {
        new Thread(() -> {
            File file = update.getFile();
            if (file != null && file.exists() && !file.delete()) {
                Log.e(TAG, "Could not delete " + file.getAbsolutePath());
            }
            mUpdatesLocalDataSource.removeUpdate(update.getDownloadId());
        }).start();
    }

    public void deleteUpdate(String downloadId) {
        Log.d(TAG, "Deleting update: " + downloadId);
        if (downloadId == null || !mDownloads.containsKey(downloadId) || isDownloading(downloadId)) {
            return;
        }
        DownloadEntry entry = mDownloads.get(downloadId);
        if (entry != null) {
            Update update;
            synchronized (entry) {
                update = entry.mUpdate.toBuilder()
                        .setStatus(UpdateStatus.DELETED)
                        .setProgress(0)
                        .build();
                entry.mUpdate = update;
            }
            mInstallErrorCodes.remove(downloadId);
            deleteUpdateAsync(update);

            if (!update.isAvailableOnline()) {
                Log.d(TAG, "Download no longer available online, removing");
                mDownloads.remove(downloadId);
                notifyUpdateDelete(downloadId);
            } else {
                notifyUpdateChange(downloadId);
            }
        }
    }

    public void cancelDownload(String downloadId) {
        Log.d(TAG, "Cancelling download: " + downloadId);
        if (downloadId == null) {
            return;
        }
        DownloadEntry entry = mDownloads.get(downloadId);
        if (entry == null) {
            return;
        }
        // Pause the download if it's active
        DownloadClient client;
        synchronized (entry) {
            client = entry.mDownloadClient;
        }
        if (client != null) {
            client.cancel();
            removeDownloadClient(entry);
        }
        Update update;
        synchronized (entry) {
            update = entry.mUpdate.toBuilder()
                    .setStatus(UpdateStatus.DELETED)
                    .setProgress(0)
                    .setEta(0)
                    .setSpeed(0)
                    .build();
            entry.mUpdate = update;
        }
        mInstallErrorCodes.remove(downloadId);
        deleteUpdateAsync(update);

        if (!update.isAvailableOnline()) {
            Log.d(TAG, "Download no longer available online, removing");
            mDownloads.remove(downloadId);
            notifyUpdateDelete(downloadId);
        } else {
            notifyUpdateChange(downloadId);
        }
        tryReleaseWakelock();
    }

    public List<Update> getUpdates() {
        List<Update> updates = new ArrayList<>();
        for (DownloadEntry entry : mDownloads.values()) {
            synchronized (entry) {
                updates.add(entry.mUpdate);
            }
        }
        return updates;
    }

    public Update getUpdate(String downloadId) {
        if (downloadId == null) {
            return null;
        }
        DownloadEntry entry = mDownloads.get(downloadId);
        if (entry == null) {
            return null;
        }
        synchronized (entry) {
            return entry.mUpdate;
        }
    }

    public void setUpdate(String downloadId, Update update) {
        if (downloadId == null || update == null) {
            return;
        }
        DownloadEntry entry = mDownloads.get(downloadId);
        if (entry != null) {
            synchronized (entry) {
                entry.mUpdate = update;
            }
        }
    }

    public boolean isDownloading(String downloadId) {
        if (downloadId == null) {
            return false;
        }
        DownloadEntry entry = mDownloads.get(downloadId);
        return entry != null && entry.mDownloadClient != null;
    }

    public boolean hasActiveDownloads() {
        return mActiveDownloads.get() > 0;
    }

    public boolean isVerifyingUpdate() {
        return !mVerifyingUpdates.isEmpty();
    }

    public boolean isVerifyingUpdate(String downloadId) {
        return downloadId != null && mVerifyingUpdates.contains(downloadId);
    }

    public boolean isInstallingUpdate() {
        return UpdateInstaller.isInstalling() ||
                ABUpdateInstaller.isInstallingUpdate(mContext);
    }

    public boolean isInstallingUpdate(String downloadId) {
        return UpdateInstaller.isInstalling(downloadId) ||
                ABUpdateInstaller.isInstallingUpdate(mContext, downloadId);
    }

    public boolean needsReboot() {
        return ABUpdateInstaller.needsReboot(mContext);
    }

    public boolean isBusy() {
        return hasActiveDownloads() || isVerifyingUpdate() || isInstallingUpdate() || needsReboot();
    }

    public boolean isInstallingABUpdate() {
        return ABUpdateInstaller.isInstallingUpdate(mContext);
    }

    public boolean isWaitingForReboot(String downloadId) {
        return ABUpdateInstaller.isWaitingForReboot(mContext, downloadId);
    }

    private void pauseActiveDownloads() {
        for (DownloadEntry entry : mDownloads.values()) {
            String id;
            synchronized (entry) {
                id = entry.mUpdate.getDownloadId();
            }
            if (isDownloading(id)) {
                pauseDownload(id);
            }
        }
    }

    public boolean isFullyDownloaded(Update update) {
        return update != null && update.hasFullyDownloadedPackage();
    }
}
