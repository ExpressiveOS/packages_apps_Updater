/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.updater.util

import android.os.SystemProperties
import org.expressiveos.updater.data.Update
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils
import java.io.File
import java.io.IOException

object InstallUtils {
    @JvmStatic
    fun isScratchMounted() = runCatching {
        File("/proc/mounts").useLines { lines ->
            lines.any { line ->
                val parts = line.split(" ")
                parts.size > 1 && parts[1] == "/mnt/scratch"
            }
        }
    }.getOrDefault(false)

    enum class BlockedReason {
        NONE, DOWNGRADE, VERSION_UNSUPPORTED
    }

    // Security patch levels are YYYY-MM-DD, so they compare as strings. update_engine wipes the
    // data when it installs an older patch level on an unlocked phone
    @JvmStatic
    fun isOlderPatchLevel(update: Update) = update.osPatchLevel
        ?.let { it.isNotBlank() && it < DeviceInfoUtils.buildSecurityPatch } == true

    @JvmStatic
    fun getBlockedReason(update: Update) = when {
        isOlderPatchLevel(update) -> BlockedReason.DOWNGRADE

        !DeviceInfoUtils.isDowngradingAllowed &&
                (update.timestamp < DeviceInfoUtils.buildDateTimestamp ||
                        update.osSdkLevel < DeviceInfoUtils.sdkLevel) -> BlockedReason.DOWNGRADE

        !DeviceInfoUtils.isMajorUpdateAllowed &&
                update.osSdkLevel > DeviceInfoUtils.sdkLevel -> BlockedReason.VERSION_UNSUPPORTED

        else -> BlockedReason.NONE
    }

    @JvmStatic
    fun canInstall(update: Update) = getBlockedReason(update) == BlockedReason.NONE

    @JvmStatic
    fun canStreamUpdate(update: Update, streamUpdatesEnabled: Boolean) =
        DeviceInfoUtils.isABDevice &&
                streamUpdatesEnabled &&
                update.isAvailableOnline &&
                update.hasPayloadFileRanges() &&
                !update.hasFullyDownloadedPackage() &&
                !update.hasVerifiedPackage()

    /**
     * Parses META-INF/com/android/metadata.pb and verifies target device and install preconditions
     * (timestamp, SDK level, security patch) before trusting or flashing a local OTA package.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun validatePackageMetadata(file: File): OtaMetadataParser {
        val metadata = OtaMetadataParser(file)
        val device = SystemProperties.get("ro.product.device")
            .ifEmpty { DeviceInfoUtils.device }
        if (metadata.devices.isNotEmpty() && device !in metadata.devices) {
            throw IOException("Package is for ${metadata.devices}, not $device")
        }
        val metadataUpdate = Update(
            timestamp = if (metadata.timestamp > 0L) metadata.timestamp else DeviceInfoUtils.buildDateTimestamp,
            osPatchLevel = metadata.securityPatchLevel.ifBlank { null },
            osSdkLevel = if (metadata.sdkLevel > 0) metadata.sdkLevel else DeviceInfoUtils.sdkLevel,
        )
        val blockedReason = getBlockedReason(metadataUpdate)
        if (blockedReason != BlockedReason.NONE) {
            throw IOException("Package preconditions failed: $blockedReason")
        }
        return metadata
    }
}
