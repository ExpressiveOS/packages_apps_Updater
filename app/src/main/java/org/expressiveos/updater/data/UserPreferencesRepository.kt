/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.updater.data

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils
import org.expressiveos.updater.updatescheck.UpdatesCheckWorker
import java.io.IOException

private const val TAG = "UserPreferencesRepo"
private const val USER_PREFERENCES_DATASTORE_NAME = "user_prefs"

private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = USER_PREFERENCES_DATASTORE_NAME,
    corruptionHandler = ReplaceFileCorruptionHandler {
        emptyPreferences()
    },
)

private object UserPreferencesKeys {
    val AB_PERF_MODE = booleanPreferencesKey("ab_perf_mode")
    val AUTO_DELETE = booleanPreferencesKey("auto_delete_updates")
    val CHECK_INTERVAL = stringPreferencesKey("check_interval")
    val METERED_NETWORK_WARNING = booleanPreferencesKey("metered_network_warning")
    val PERIODIC_CHECK_ENABLED = booleanPreferencesKey("periodic_check_enabled")
    val SHOW_LOGO = booleanPreferencesKey("show_logo")
    val SHOW_UPDATER_ICON = booleanPreferencesKey("show_updater_icon")
    val STREAM_UPDATES = booleanPreferencesKey("stream_updates")
}

class UserPreferencesRepository(context: Context) {
    private val appContext = context.applicationContext
    private val userPreferences = appContext.userPreferencesDataStore
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val userPreferencesFlow = userPreferences.data.catch { exception ->
        if (exception is IOException) {
            Log.w(TAG, "Error reading user preferences DataStore", exception)
            emit(emptyPreferences())
        } else {
            throw exception
        }
    }

    @Volatile private var cachedAbPerfMode: Boolean? = null
    @Volatile private var cachedAutoDelete: Boolean? = null
    @Volatile private var cachedMeteredNetworkWarning: Boolean? = null
    @Volatile private var cachedStreamUpdates: Boolean? = null

    init {
        ioScope.launch {
            userPreferencesFlow.collect { prefs ->
                cachedAbPerfMode = prefs[UserPreferencesKeys.AB_PERF_MODE] ?: DEFAULT_AB_PERF_MODE
                cachedAutoDelete = prefs[UserPreferencesKeys.AUTO_DELETE] ?: DEFAULT_AUTO_DELETE
                cachedMeteredNetworkWarning =
                    prefs[UserPreferencesKeys.METERED_NETWORK_WARNING] ?: DEFAULT_METERED_WARNING
                cachedStreamUpdates =
                    prefs[UserPreferencesKeys.STREAM_UPDATES] ?: DEFAULT_STREAM_UPDATES
            }
        }
    }

    private inline fun readCachedOrFallback(
        cached: Boolean?,
        defaultValue: Boolean,
        crossinline loader: suspend () -> Boolean,
    ): Boolean {
        if (cached != null) return cached
        // Steady-state reads hit the async IO cache above with zero blocking. On a cold-start
        // race before prefetch finishes, bound any main-thread wait off-main to avoid ANR.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(200L) { loader() } ?: defaultValue
            }
        }
        return runBlocking(Dispatchers.IO) { loader() }
    }

    val abPerfModeFlow: Flow<Boolean> = userPreferencesFlow.map { preferences ->
        preferences[UserPreferencesKeys.AB_PERF_MODE] ?: DEFAULT_AB_PERF_MODE
    }

    suspend fun getAbPerfMode(): Boolean = abPerfModeFlow.first()

    fun getAbPerfModeBlocking(): Boolean =
        readCachedOrFallback(cachedAbPerfMode, DEFAULT_AB_PERF_MODE) { getAbPerfMode() }

    suspend fun setAbPerfMode(value: Boolean) {
        cachedAbPerfMode = value
        userPreferences.edit { it[UserPreferencesKeys.AB_PERF_MODE] = value }
    }

    val autoDeleteFlow: Flow<Boolean> = userPreferencesFlow.map { preferences ->
        preferences[UserPreferencesKeys.AUTO_DELETE] ?: DEFAULT_AUTO_DELETE
    }

    suspend fun getAutoDelete(): Boolean = autoDeleteFlow.first()

    fun getAutoDeleteBlocking(): Boolean =
        readCachedOrFallback(cachedAutoDelete, DEFAULT_AUTO_DELETE) { getAutoDelete() }

    suspend fun setAutoDelete(value: Boolean) {
        cachedAutoDelete = value
        userPreferences.edit { it[UserPreferencesKeys.AUTO_DELETE] = value }
    }

    val meteredNetworkWarningFlow: Flow<Boolean> = userPreferencesFlow.map { preferences ->
        preferences[UserPreferencesKeys.METERED_NETWORK_WARNING] ?: DEFAULT_METERED_WARNING
    }

    suspend fun getMeteredNetworkWarning(): Boolean = meteredNetworkWarningFlow.first()

    fun getMeteredNetworkWarningBlocking(): Boolean =
        readCachedOrFallback(cachedMeteredNetworkWarning, DEFAULT_METERED_WARNING) {
            getMeteredNetworkWarning()
        }

    suspend fun setMeteredNetworkWarning(value: Boolean) {
        cachedMeteredNetworkWarning = value
        userPreferences.edit { it[UserPreferencesKeys.METERED_NETWORK_WARNING] = value }
    }

    val checkIntervalFlow: Flow<CheckInterval> = userPreferencesFlow.map { preferences ->
        CheckInterval.fromStorageValue(preferences[UserPreferencesKeys.CHECK_INTERVAL])
    }

    suspend fun getCheckInterval(): CheckInterval = checkIntervalFlow.first()

    suspend fun setCheckInterval(interval: CheckInterval) {
        userPreferences.edit { it[UserPreferencesKeys.CHECK_INTERVAL] = interval.storageValue }
        if (getPeriodicCheckEnabled()) {
            UpdatesCheckWorker.reschedulePeriodicCheck(appContext)
        }
    }

    val periodicCheckEnabledFlow: Flow<Boolean> = userPreferencesFlow.map { preferences ->
        preferences[UserPreferencesKeys.PERIODIC_CHECK_ENABLED] ?: true
    }

    suspend fun getPeriodicCheckEnabled(): Boolean = periodicCheckEnabledFlow.first()

    suspend fun setPeriodicCheckEnabled(enabled: Boolean) {
        userPreferences.edit { it[UserPreferencesKeys.PERIODIC_CHECK_ENABLED] = enabled }
        if (enabled) {
            UpdatesCheckWorker.schedulePeriodicCheck(appContext)
        } else {
            UpdatesCheckWorker.cancelPeriodicCheck(appContext)
        }
    }

    val streamUpdatesFlow: Flow<Boolean> = userPreferencesFlow.map { preferences ->
        preferences[UserPreferencesKeys.STREAM_UPDATES] ?: DEFAULT_STREAM_UPDATES
    }

    suspend fun getStreamUpdates(): Boolean = streamUpdatesFlow.first()

    fun getStreamUpdatesBlocking(): Boolean =
        readCachedOrFallback(cachedStreamUpdates, DEFAULT_STREAM_UPDATES) { getStreamUpdates() }

    suspend fun setStreamUpdates(value: Boolean) {
        cachedStreamUpdates = value
        userPreferences.edit { it[UserPreferencesKeys.STREAM_UPDATES] = value }
    }

    val showLogoFlow: Flow<Boolean> = userPreferencesFlow.map { preferences ->
        preferences[UserPreferencesKeys.SHOW_LOGO] ?: true
    }

    suspend fun setShowLogo(value: Boolean) {
        userPreferences.edit { it[UserPreferencesKeys.SHOW_LOGO] = value }
    }

    val showUpdaterIconFlow: Flow<Boolean> = userPreferencesFlow.map { preferences ->
        preferences[UserPreferencesKeys.SHOW_UPDATER_ICON] ?: false
    }

    suspend fun setShowUpdaterIcon(value: Boolean) {
        userPreferences.edit { it[UserPreferencesKeys.SHOW_UPDATER_ICON] = value }
    }

    fun getRecoveryUpdateEnabled(): Boolean = DeviceInfoUtils.isRecoveryUpdateEnabled

    fun setRecoveryUpdateEnabled(enabled: Boolean) {
        DeviceInfoUtils.isRecoveryUpdateEnabled = enabled
    }

    private companion object {
        const val DEFAULT_AB_PERF_MODE = false
        const val DEFAULT_AUTO_DELETE = true
        const val DEFAULT_METERED_WARNING = true
        const val DEFAULT_STREAM_UPDATES = true
    }
}
