/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.updater.updatescheck

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import org.expressiveos.updater.UpdaterApplication
import org.expressiveos.updater.data.CheckInterval
import org.expressiveos.updater.data.source.network.HttpStatusException
import java.io.IOException
import kotlin.time.Duration.Companion.hours
import kotlin.time.toJavaDuration

class UpdatesCheckWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            val application = applicationContext as UpdaterApplication
            val fetchedAt = application.updatesRepository.fetchUpdates(notifyNew = true)
            if (fetchedAt != null) {
                application.appStateRepository.setLastCheckedTimestamp(fetchedAt)
                Result.success()
            } else {
                Log.w(TAG, "Update check skipped (offline); attempt=$runAttemptCount")
                if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SerializationException) {
            Log.e(TAG, "Update check failed due to malformed response", e)
            Result.failure()
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Update check failed due to invalid configuration", e)
            Result.failure()
        } catch (e: HttpStatusException) {
            Log.e(TAG, "Update check failed with HTTP ${e.code}; attempt=$runAttemptCount", e)
            if (e.isRetryable && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        } catch (e: IOException) {
            Log.e(TAG, "Update check failed with I/O error; attempt=$runAttemptCount", e)
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        } catch (e: Exception) {
            Log.e(TAG, "Update check failed with non-retryable error", e)
            Result.failure()
        }
    }

    companion object {
        private const val TAG = "UpdatesCheckWorker"
        private const val MAX_RETRY_ATTEMPTS = 3

        private const val WORK_NAME_ONESHOT = "update_check_oneshot"
        private const val WORK_NAME_PERIODIC = "update_check_periodic"

        private val networkConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        @JvmStatic
        fun cancelPeriodicCheck(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_PERIODIC)
        }

        @JvmStatic
        fun scheduleOneshotCheck(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_ONESHOT,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<UpdatesCheckWorker>()
                    .setConstraints(networkConstraints)
                    .build(),
            )
        }

        @JvmStatic
        @JvmOverloads
        fun schedulePeriodicCheck(context: Context, onComplete: Runnable? = null) {
            CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                try {
                    val appContext = context.applicationContext
                    val prefs = (appContext as UpdaterApplication).userPreferencesRepository
                    if (prefs.getPeriodicCheckEnabled()) {
                        enqueuePeriodicCheck(
                            appContext,
                            prefs.getCheckInterval(),
                            ExistingPeriodicWorkPolicy.KEEP
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to schedule periodic check", e)
                } finally {
                    onComplete?.run()
                }
            }
        }

        @JvmStatic
        fun reschedulePeriodicCheck(context: Context) {
            CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
                try {
                    val appContext = context.applicationContext
                    val prefs = (appContext as UpdaterApplication).userPreferencesRepository
                    if (!prefs.getPeriodicCheckEnabled()) {
                        cancelPeriodicCheck(appContext)
                    } else {
                        enqueuePeriodicCheck(
                            appContext,
                            prefs.getCheckInterval(),
                            ExistingPeriodicWorkPolicy.UPDATE
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to reschedule periodic check", e)
                }
            }
        }

        private fun enqueuePeriodicCheck(
            context: Context,
            interval: CheckInterval,
            policy: ExistingPeriodicWorkPolicy,
        ) {
            val request =
                PeriodicWorkRequestBuilder<UpdatesCheckWorker>(interval.duration.toJavaDuration())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1.hours.toJavaDuration())
                    .setConstraints(networkConstraints)
                    .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME_PERIODIC,
                policy,
                request,
            )
            Log.d(TAG, "Scheduled periodic check (policy=$policy, interval=${interval.duration})")
        }
    }
}
