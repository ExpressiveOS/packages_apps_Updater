/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.updater.data

import android.content.Context
import android.util.Log
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import org.expressiveos.updater.controller.UpdaterController
import org.expressiveos.updater.data.source.local.UpdatesLocalDataSource
import org.expressiveos.updater.data.source.network.UpdatesNetworkDataSource
import org.expressiveos.updater.data.source.network.toSupportInfo
import org.expressiveos.updater.data.source.network.toUpdate
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils
import org.expressiveos.updater.misc.Constants
import org.expressiveos.updater.notifications.NotificationHelper
import org.expressiveos.updater.util.InstallUtils
import org.expressiveos.updater.util.NetworkMonitor
import org.expressiveos.updater.util.SystemUpdateInfoPublisher
import java.io.IOException

private const val TAG = "UpdatesRepository"

class UpdatesRepository(
    context: Context,
    private val networkMonitor: NetworkMonitor,
    private val notificationHelper: NotificationHelper,
    private val networkDataSource: UpdatesNetworkDataSource,
    private val localDataSource: UpdatesLocalDataSource,
    private val systemUpdateInfoPublisher: SystemUpdateInfoPublisher,
    private val appStateRepository: AppStateRepository,
) {
    private val appContext = context.applicationContext

    fun observeLocalUpdates(): Flow<List<Update>> =
        localDataSource.observeUpdates().map { updates ->
            preferIncrementals(updates.filter { filterUpdates(it) })
        }

    /**
     * Purges updates that are no longer newer than the running build or fail downgrade checks.
     * Deletes temporary downloads for network updates while keeping user files for local imports.
     */
    suspend fun pruneStaleUpdates() = withContext(Dispatchers.IO) {
        val localUpdates = localDataSource.getUpdates()
        localUpdates.filter { !filterUpdates(it) && !isProtectedUpdate(it) }.forEach {
            if (it.downloadId != Update.LOCAL_ID) {
                it.file?.delete()
            }
            localDataSource.removeUpdate(it.downloadId)
        }
    }

    /**
     * Fetches available updates from the server, syncs the local database, and posts a
     * notification if new updates are found. Callers observe [observeLocalUpdates] for results —
     * Room only emits when the stored data actually changes.
     *
     * @param notifyNew post the "new updates" notification when the feed offers an update that
     *   is not stored yet (the background check passes true).
     * @return the timestamp of the fetch, or null if skipped due to no network.
     * @throws IOException on network or HTTP errors.
     * @throws SerializationException if the response cannot be parsed.
     */
    suspend fun fetchUpdates(notifyNew: Boolean = false): Long? {
        if (!networkMonitor.currentNetworkState.isOnline) return null

        pruneStaleUpdates()

        val localUpdates = withContext(Dispatchers.IO) {
            localDataSource.getUpdates()
        }.associateBy { it.downloadId }

        val networkResponse = withContext(Dispatchers.IO) {
            networkDataSource.fetchUpdates()
        }
        appStateRepository.setSupportInfo(
            networkResponse.maxByOrNull { it.timestamp }?.toSupportInfo() ?: SupportInfo()
        )
        val networkUpdates = preferIncrementals(
            networkResponse.map { it.toUpdate() }.filter { filterUpdates(it) }
        )

        val networkIds = networkUpdates.map { it.downloadId }.toSet()

        // Don't require stored updates: the store is empty before every release (rows for the
        // installed build are swept above), so that check meant no release ever notified.
        if (notifyNew && networkUpdates.any { it.downloadId !in localUpdates }) {
            notificationHelper.showNewUpdatesNotification()
        }

        withContext(Dispatchers.IO) {
            // Merge local state into each network update and upsert into the DB.
            // Room's observeUpdates() Flow will emit automatically if anything changed.
            networkUpdates.forEach { networkUpdate ->
                val local = localUpdates[networkUpdate.downloadId]
                val update = if (local != null && local.status.persistentStatus > 0) {
                    networkUpdate.copy(status = local.status, file = local.file)
                } else {
                    networkUpdate
                }
                localDataSource.addUpdate(update)
            }

            // Delete temp files and DB entries for updates no longer advertised by the server,
            // while protecting any active download/verify/install/pending-reboot update.
            localUpdates.values.filter {
                it.downloadId !in networkIds &&
                    it.downloadId != Update.LOCAL_ID &&
                    it.downloadUrl != null &&
                    !isProtectedUpdate(it)
            }.forEach {
                it.file?.delete()
                localDataSource.removeUpdate(it.downloadId)
            }
        }
        systemUpdateInfoPublisher.publish()

        return System.currentTimeMillis()
    }

    private fun isProtectedUpdate(update: Update): Boolean {
        val downloadId = update.downloadId
        val controller = UpdaterController.peekInstance()
        val liveStatus = controller?.getUpdate(downloadId)?.status
        val effectiveStatus = liveStatus ?: update.status
        if (effectiveStatus in PROTECTED_STATUSES) {
            return true
        }
        if (controller != null && (
                controller.isDownloading(downloadId) ||
                controller.isVerifyingUpdate(downloadId) ||
                controller.isInstallingUpdate(downloadId) ||
                controller.isWaitingForReboot(downloadId)
            )
        ) {
            return true
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
        val installingId = prefs.getString(Constants.PREF_INSTALLING_AB_ID, null)
        val needsRebootId = prefs.getString(Constants.PREF_NEEDS_REBOOT_ID, null)
        return downloadId == installingId || downloadId == needsRebootId
    }

    private fun filterUpdates(update: Update): Boolean {
        // An incremental update only installs over the exact build it was made from: update_engine
        // refuses any other after the download. Checked here so cached rows are pruned after reboot
        // even without a network refresh.
        if (update.baseTimestamp != null &&
            update.baseTimestamp != DeviceInfoUtils.buildDateTimestamp
        ) {
            Log.d(TAG, "${update.name} is an incremental update for another build")
            return false
        }

        val isCurrentBuild = update.timestamp == DeviceInfoUtils.buildDateTimestamp
        val isOlderBuild = update.timestamp < DeviceInfoUtils.buildDateTimestamp

        if (!DeviceInfoUtils.isDowngradingAllowed && (isOlderBuild || isCurrentBuild)) {
            Log.d(TAG, "${update.name} is not newer than the current build")
            return false
        }

        if (update.osSdkLevel < DeviceInfoUtils.sdkLevel) {
            Log.d(TAG, "${update.name} is older than current Android version")
            return false
        }

        if (InstallUtils.isOlderPatchLevel(update)) {
            Log.d(TAG, "${update.name} has an older security patch than this build")
            return false
        }
        return true
    }

    internal companion object {
        private val PROTECTED_STATUSES = setOf(
            UpdateStatus.STARTING,
            UpdateStatus.DOWNLOADING,
            UpdateStatus.PAUSED,
            UpdateStatus.PAUSED_ERROR,
            UpdateStatus.VERIFYING,
            UpdateStatus.INSTALLING,
            UpdateStatus.INSTALLATION_SUSPENDED,
            UpdateStatus.UPDATED_NEED_REBOOT,
        )

        /**
         * When both an applicable incremental package and a full package are offered for the
         * same target build timestamp, prefer the incremental and drop the redundant full one.
         */
        internal fun preferIncrementals(updates: List<Update>): List<Update> {
            val incrementalTimestamps = updates
                .mapNotNull { if (it.baseTimestamp != null) it.timestamp else null }
                .toSet()
            if (incrementalTimestamps.isEmpty()) return updates
            return updates.filterNot {
                it.baseTimestamp == null && it.timestamp in incrementalTimestamps
            }
        }
    }
}
