/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalSerializationApi::class)

package org.expressiveos.updater.data.source.network

import android.util.Log
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import org.expressiveos.updater.data.SupportInfo
import org.expressiveos.updater.data.Update
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils
import org.expressiveos.updater.misc.Constants

private const val TAG = "NetworkUpdate"

// Commented out fields below are available in production, but not needed in runtime.
// If you wish to uncomment any of them, please update the README.md to indicate that.

@Suppress("PROVIDED_RUNTIME_TOO_LOW")
@Serializable
@JsonIgnoreUnknownKeys
data class NetworkUpdates(
    @SerialName("response") val response: List<NetworkUpdate>,
)

@Suppress("PROVIDED_RUNTIME_TOO_LOW")
@Serializable
@JsonIgnoreUnknownKeys
data class NetworkUpdate(
    // An incremental update: the build date (timestamp) of the one build it applies to
    @SerialName("base_timestamp") val baseTimestamp: Long? = null,
    @SerialName("buildtype") val buildType: String? = null,
    // @SerialName("device") val device: String,
    @SerialName("download") val download: String,
    @SerialName("filename") val filename: String,
    @SerialName("firmware") val firmware: String? = null,
    @SerialName("forum") val forum: String? = null,
    @SerialName("maintainer") val maintainer: String? = null,
    // @SerialName("md5") val md5: String,
    // @SerialName("oem") val oem: String,
    @SerialName("os_patch_level") val osPatchLevel: String? = null,
    @SerialName("os_sdk_level") val osSdkLevel: Int? = null,
    @SerialName("ota_property_files") val otaPropertyFiles: String? = null,
    @SerialName("paypal") val paypal: String? = null,
    @SerialName("sha256") val sha256: String,
    @SerialName("size") val size: Long,
    @SerialName("timestamp") val timestamp: Long,
    @SerialName("version") val version: String,
)

private data class PackageFileRange(
    val offset: Long,
    val size: Long,
)

private fun String.parsePackageFileRanges(): Map<String, PackageFileRange> =
    split(",").mapNotNull { token ->
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return@mapNotNull null
        val parts = trimmed.split(":")
        if (parts.size < 3) {
            Log.w(TAG, "Ignoring malformed ota_property_files token: $trimmed")
            return@mapNotNull null
        }
        val name = parts[0].trim()
        val offset = parts[1].trim().toLongOrNull()
        val size = parts[2].trim().toLongOrNull()
        if (name.isEmpty() || offset == null || size == null || offset < 0L || size <= 0L) {
            Log.w(TAG, "Ignoring invalid ota_property_files range: $trimmed")
            return@mapNotNull null
        }
        name to PackageFileRange(offset = offset, size = size)
    }.toMap()

fun NetworkUpdate.toUpdate(): Update {
    val packageFileRanges = otaPropertyFiles?.parsePackageFileRanges().orEmpty()
    val payloadMetadataRange = packageFileRanges[Constants.AB_PAYLOAD_METADATA_PATH]
    val payloadRange = packageFileRanges[Constants.AB_PAYLOAD_BIN_PATH]
    val payloadPropertiesRange = packageFileRanges[Constants.AB_PAYLOAD_PROPERTIES_PATH]

    return Update(
        downloadId = sha256,
        name = filename,
        timestamp = timestamp,
        type = buildType,
        fileSize = size,
        downloadUrl = download,
        version = version,
        osPatchLevel = osPatchLevel,
        // The ExpressiveOS feed doesn't advertise its builds' SDK level; assume the running one
        // so they aren't treated as Android downgrades.
        osSdkLevel = osSdkLevel ?: DeviceInfoUtils.sdkLevel,
        payloadMetadataOffset = payloadMetadataRange?.offset,
        payloadMetadataSize = payloadMetadataRange?.size,
        payloadOffset = payloadRange?.offset,
        payloadSize = payloadRange?.size,
        payloadPropertiesOffset = payloadPropertiesRange?.offset,
        payloadPropertiesSize = payloadPropertiesRange?.size,
        isAvailableOnline = true,
        baseTimestamp = baseTimestamp,
    )
}

fun NetworkUpdate.toSupportInfo() = SupportInfo(
    maintainer = maintainer?.takeIf { it.isNotBlank() },
    forum = forum?.takeIf { it.isNotBlank() },
    firmware = firmware?.takeIf { it.isNotBlank() },
    paypal = paypal?.takeIf { it.isNotBlank() },
)
