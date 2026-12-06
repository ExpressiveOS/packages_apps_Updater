/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-FileCopyrightText: 2026 ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)

package org.expressiveos.updater.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.android.axion.compose.expressive.ExpressiveMorphButton
import com.android.axion.compose.expressive.ExpressiveMorphLoadingIndicator
import com.android.axion.compose.expressive.ExpressiveShapePreset
import com.android.axion.compose.expressive.ExpressiveSnackbarHost
import com.android.axion.compose.expressive.ExpressiveToolbarPrimaryPill
import com.android.axion.compose.expressive.ExpressiveWavyLinearProgress
import com.android.axion.compose.expressive.rememberExpressiveHaptics
import com.android.axion.compose.preferences.BasePreference
import com.android.axion.compose.preferences.ExpressiveShapes
import com.android.axion.compose.preferences.PreferenceGroup
import com.android.axion.compose.preferences.PreferencePosition
import com.android.axion.compose.preferences.PreferenceTokens
import com.android.axion.compose.preferences.preferenceShape
import com.android.axion.compose.scaffold.ExpressiveBackButton
import com.android.axion.compose.theme.AxionTheme
import com.android.axion.compose.theme.withTabularNums
import com.android.settingslib.spa.debug.UiModePreviews
import java.util.Date
import java.util.Locale
import org.expressiveos.updater.R
import org.expressiveos.updater.data.ChangelogState
import org.expressiveos.updater.data.SupportInfo
import org.expressiveos.updater.deviceinfo.DeviceInfoUtils
import org.expressiveos.updater.misc.Utils
import org.expressiveos.updater.updates.action.UpdateAction
import org.expressiveos.updater.updates.action.UpdateActionType
import org.expressiveos.updater.updates.state.ProgressState
import org.expressiveos.updater.updates.state.UpdateItemState
import org.expressiveos.updater.util.RootApps
import org.expressiveos.updater.util.StringUtil

private val ContentMaxWidth = 600.dp
private val HorizontalPadding = 20.dp
private val TopLogoHeight = 40.dp
private val FloatingToolbarClearance = 124.dp
private val FloatingToolbarSnackbarOffset = 96.dp

data class UpdateErrorBanner(
    val downloadId: String,
    val title: String,
    val message: String,
    val canRetry: Boolean = true,
)

@Composable
fun SystemUpdateScreen(
    headline: String,
    supportingText: String?,
    supportingTextIsError: Boolean = false,
    isBusy: Boolean,
    canCheckForUpdates: Boolean,
    showDeviceInfo: Boolean,
    lastCheckedTimestamp: Long,
    onBackClick: () -> Unit,
    onCheckClick: () -> Unit,
    onLocalUpdateClick: () -> Unit,
    onPreferencesClick: () -> Unit,
    modifier: Modifier = Modifier,
    updateItem: UpdateItemState? = null,
    supportInfo: SupportInfo = SupportInfo(),
    showLogo: Boolean = true,
    showUpdaterIcon: Boolean = false,
    changelogState: ChangelogState = ChangelogState.Idle,
    errorBanner: UpdateErrorBanner? = null,
    onRetryErrorBanner: () -> Unit = {},
    onDismissErrorBanner: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onUpdateAction: (UpdateAction) -> Unit = {},
) {
    val showCheckButton = !isBusy && updateItem == null
    val hasFloatingBar = showCheckButton || (!isBusy && updateItem != null)
    val isActivelyWorking = isBusy || updateItem?.progress != null
    val layoutDirection = LocalLayoutDirection.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val safeHorizontal = WindowInsets.safeDrawing
        .only(WindowInsetsSides.Horizontal)
        .asPaddingValues()
    val safeStart = safeHorizontal.calculateStartPadding(layoutDirection)
    val safeEnd = safeHorizontal.calculateEndPadding(layoutDirection)
    val density = LocalDensity.current
    var floatingBarHeightPx by remember { mutableIntStateOf(0) }
    val measuredFloatingBarClearance = if (floatingBarHeightPx > 0) {
        with(density) { floatingBarHeightPx.toDp() } + 24.dp
    } else {
        0.dp
    }
    val bottomContentClearance = if (hasFloatingBar) {
        maxOf(navBarBottom + FloatingToolbarClearance, measuredFloatingBarClearance)
    } else {
        navBarBottom + 24.dp
    }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                SystemUpdateTopBar(
                    onBackClick = onBackClick,
                    showCheckAction = !showCheckButton,
                    canCheckForUpdates = canCheckForUpdates,
                    onCheckClick = onCheckClick,
                    onLocalUpdateClick = onLocalUpdateClick,
                    onPreferencesClick = onPreferencesClick,
                    showUpdaterIcon = showUpdaterIcon,
                    showLogo = showLogo,
                    supportInfo = supportInfo,
                    updateOverflowActions = updateItem?.actions?.overflow ?: emptyList(),
                    onUpdateAction = onUpdateAction,
                )
            },
        ) { paddingValues ->
            if (isBusy) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            top = paddingValues.calculateTopPadding(),
                            bottom = navBarBottom + 24.dp,
                            start = safeStart + HorizontalPadding,
                            end = safeEnd + HorizontalPadding,
                        ),
                ) {
                    val animationSize = minOf(280.dp, (maxHeight * 0.45f).coerceAtLeast(120.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(
                            modifier = Modifier.widthIn(max = ContentMaxWidth),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(modifier = Modifier.height(12.dp))
                            ExpressiveHeroEmblem(
                                active = true,
                                icon = Icons.Outlined.Refresh,
                                size = 76.dp,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            ScreenHeader(
                                headline = headline,
                                centered = true,
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            ExpressiveWavyLinearProgress(
                                progress = null,
                                modifier = Modifier.fillMaxWidth(),
                                strokeWidth = 5.dp,
                                amplitudeDp = 3.dp,
                            )
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = animationSize),
                            contentAlignment = Alignment.Center,
                        ) {
                            UpdateCheckAnimation(size = animationSize)
                        }
                    }
                }
                return@Scaffold
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = paddingValues.calculateTopPadding() + 8.dp,
                    bottom = bottomContentClearance,
                    start = safeStart,
                    end = safeEnd,
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (errorBanner != null) {
                    item(key = "error_banner") {
                        Column(
                            modifier = Modifier
                                .widthIn(max = ContentMaxWidth)
                                .fillMaxWidth()
                                .padding(horizontal = HorizontalPadding),
                        ) {
                            UpdateErrorBannerCard(
                                banner = errorBanner,
                                onRetry = onRetryErrorBanner,
                                onDismiss = onDismissErrorBanner,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }

                item(key = "hero_header") {
                    Box(
                        modifier = Modifier
                            .widthIn(max = ContentMaxWidth)
                            .fillMaxWidth()
                            .padding(horizontal = HorizontalPadding),
                    ) {
                        HeroHeaderSection(
                            headline = headline,
                            supportingText = supportingText,
                            supportingTextIsError = supportingTextIsError,
                            showLogoBanner = showDeviceInfo && showLogo && showUpdaterIcon,
                            updateItem = updateItem,
                            active = isActivelyWorking,
                        )
                    }
                }

                if (showDeviceInfo || lastCheckedTimestamp > 0) {
                    item(key = "device_status") {
                        Column(
                            modifier = Modifier
                                .widthIn(max = ContentMaxWidth)
                                .fillMaxWidth()
                                .padding(horizontal = HorizontalPadding),
                        ) {
                            Spacer(modifier = Modifier.height(24.dp))
                            DeviceStatusSegmentedGroup(
                                showDeviceInfo = showDeviceInfo,
                                maintainer = supportInfo.maintainer,
                                lastCheckedTimestamp = lastCheckedTimestamp,
                            )
                        }
                    }
                }

                updateItem?.let { item ->
                    item(key = "update_details") {
                        Column(
                            modifier = Modifier
                                .widthIn(max = ContentMaxWidth)
                                .fillMaxWidth()
                                .padding(horizontal = HorizontalPadding),
                        ) {
                            Spacer(modifier = Modifier.height(20.dp))
                            UpdateDetailsSection(
                                item = item,
                                changelogState = changelogState,
                            )
                        }
                    }
                }
            }
        }

        ExpressiveSnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = safeStart + HorizontalPadding,
                    end = safeEnd + HorizontalPadding,
                    bottom = if (hasFloatingBar) FloatingToolbarSnackbarOffset else 16.dp,
                ),
        )

        if (showCheckButton) {
            CheckForUpdateFloatingBar(
                enabled = canCheckForUpdates,
                onClick = onCheckClick,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { floatingBarHeightPx = it.height },
            )
        } else if (!isBusy && updateItem != null) {
            UpdateActionFloatingBar(
                item = updateItem,
                onAction = onUpdateAction,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { floatingBarHeightPx = it.height },
            )
        }
    }
}

@Composable
private fun UpdateErrorBannerCard(
    banner: UpdateErrorBanner,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberExpressiveHaptics()
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(PreferenceTokens.CornerRadiusOuter),
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = colors.onErrorContainer,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = banner.title,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = colors.onErrorContainer,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = banner.message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onErrorContainer,
            )
            Spacer(modifier = Modifier.height(14.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = {
                        haptics.performStepTick()
                        onDismiss()
                    },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.onErrorContainer.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = colors.onErrorContainer,
                    ),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.action_dismiss),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Button(
                    onClick = {
                        haptics.performConfirm()
                        onRetry()
                    },
                    enabled = banner.canRetry,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.error,
                        contentColor = colors.onError,
                    ),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.action_retry),
                        style = MaterialTheme.typography.labelLargeEmphasized,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroHeaderSection(
    headline: String,
    supportingText: String?,
    supportingTextIsError: Boolean,
    showLogoBanner: Boolean,
    updateItem: UpdateItemState?,
    active: Boolean,
) {
    val heroIcon = when {
        supportingTextIsError -> Icons.Outlined.ErrorOutline
        updateItem?.actions?.primary?.type == UpdateActionType.REBOOT -> Icons.Outlined.RestartAlt
        updateItem?.progress != null -> Icons.Outlined.SystemUpdateAlt
        updateItem != null -> Icons.Outlined.Download
        else -> Icons.Outlined.CheckCircle
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PreferenceTokens.CornerRadiusOuter),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (showLogoBanner) {
                ExpressiveLogoGlow(
                    contentDescription = stringResource(R.string.brand_name),
                    activePulse = active,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                )
            }

            ExpressiveHeroEmblem(
                active = active,
                icon = heroIcon,
                size = 72.dp,
            )

            Spacer(modifier = Modifier.height(16.dp))

            ScreenHeader(
                headline = headline,
                centered = true,
            )

            val statusBadgeText = updateItem?.status?.takeIf { it.isNotEmpty() }
            if (statusBadgeText != null) {
                Spacer(modifier = Modifier.height(12.dp))
                MetricPillChip(
                    text = statusBadgeText,
                    icon = Icons.Outlined.Verified,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }

            supportingText?.let { text ->
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = CircleShape,
                    color = if (supportingTextIsError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMediumEmphasized,
                        color = if (supportingTextIsError) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateDetailsSection(
    item: UpdateItemState,
    changelogState: ChangelogState,
) {
    val context = LocalContext.current
    val rootApp = remember(context, item.downloadId, item.actions.primary.type) {
        RootApps.find(context)
    }
    val showRootRetentionCard = rootApp != null && (
        item.actions.primary.type == UpdateActionType.REBOOT ||
            item.actions.primary.type == UpdateActionType.PAUSE_INSTALL ||
            item.actions.primary.type == UpdateActionType.RESUME_INSTALL
        )

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item.progress?.let { progress ->
            WavyProgressCard(progress = progress)
        }

        if (showRootRetentionCard && rootApp != null) {
            RootRetentionReminderCard(rootApp = rootApp)
        }

        BuildMetadataSegmentedGroup(item = item)

        ChangelogSegmentedSection(changelogState = changelogState)
    }
}

@Composable
private fun WavyProgressCard(progress: ProgressState) {
    val configuration = LocalConfiguration.current
    val locale = remember(configuration.locales) {
        configuration.locales.get(0) ?: Locale.getDefault()
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PreferenceTokens.CornerRadiusOuter),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            when (progress) {
                is ProgressState.Determinate -> {
                    val clampedPercent = progress.percent.coerceIn(0f, 100f)
                    val formattedPercent = remember(clampedPercent, locale) {
                        String.format(locale, "%.0f%%", clampedPercent)
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formattedPercent,
                            style = updaterTabularHeadlineStyle(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (progress.speed.isNotEmpty()) {
                            MetricPillChip(
                                text = progress.speed,
                                icon = Icons.Outlined.Speed,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                tabular = true,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    ExpressiveWavyLinearProgress(
                        progress = clampedPercent / 100f,
                        modifier = Modifier.fillMaxWidth(),
                        amplitudeDp = 3.dp,
                        strokeWidth = 6.dp,
                    )

                    val hasMetaChips = progress.downloadedSize.isNotEmpty() || progress.eta.isNotEmpty()
                    if (hasMetaChips) {
                        Spacer(modifier = Modifier.height(14.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (progress.downloadedSize.isNotEmpty()) {
                                MetricPillChip(
                                    text = progress.downloadedSize,
                                    icon = Icons.Outlined.FolderZip,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    tabular = true,
                                )
                            }
                            if (progress.eta.isNotEmpty()) {
                                MetricPillChip(
                                    text = progress.eta,
                                    icon = Icons.Outlined.Timer,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    tabular = true,
                                )
                            }
                        }
                    }
                }

                ProgressState.Indeterminate -> {
                    ExpressiveWavyLinearProgress(
                        progress = null,
                        modifier = Modifier.fillMaxWidth(),
                        amplitudeDp = 3.dp,
                        strokeWidth = 6.dp,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    MetricPillChip(
                        text = stringResource(R.string.downloading_installing_caption),
                        icon = Icons.Outlined.SystemUpdateAlt,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricPillChip(
    text: String,
    icon: ImageVector? = null,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    tabular: Boolean = false,
) {
    val labelStyle = if (tabular) {
        updaterTabularLabelStyle()
    } else {
        MaterialTheme.typography.labelLargeEmphasized
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = text,
            style = labelStyle,
            color = contentColor,
        )
    }
}

@Composable
private fun RootRetentionReminderCard(rootApp: RootApps.RootApp) {
    val context = LocalContext.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PreferenceTokens.CornerRadiusOuter),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.keep_root_dialog_title),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.keep_root_notification, rootApp.label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(modifier = Modifier.height(14.dp))
            ExpressiveMorphButton(
                onClick = {
                    runCatching { context.startActivity(rootApp.launchIntent) }
                },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                selected = false,
                restingPreset = ExpressiveShapePreset.PILL,
                pressedPreset = ExpressiveShapePreset.SQUIRCLE,
                containerColor = MaterialTheme.colorScheme.onTertiaryContainer,
                contentColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            ) {
                Text(text = stringResource(R.string.keep_root_open_app, rootApp.label))
            }
        }
    }
}

@Composable
private fun BuildMetadataSegmentedGroup(item: UpdateItemState) {
    val cardSurface = MaterialTheme.colorScheme.surfaceContainerHigh
    val showsInstallInfo = item.progress == null &&
        item.actions.primary.type in setOf(
            UpdateActionType.START_DOWNLOAD,
            UpdateActionType.START_INSTALL,
        )

    val sourceChannelLabel = when {
        item.isImportedLocal -> stringResource(R.string.local_update_name)
        item.channel.isNotEmpty() -> item.channel.uppercase(Locale.ROOT)
        item.isLocal -> stringResource(R.string.download_completed_notification)
        else -> "OTA"
    }

    val packageSummary = buildList {
        add(sourceChannelLabel)
        if (item.fileSize.isNotEmpty()) {
            add(stringResource(R.string.list_update_size, item.fileSize))
        }
        if (item.androidUpdateInfo.isNotEmpty()) {
            add(item.androidUpdateInfo)
        }
    }.joinToString(" • ")

    PreferenceGroup {
        item {
            BasePreference(
                title = item.buildVersion,
                summary = item.buildDate,
                modifier = Modifier.background(cardSurface),
                icon = SystemUpdateIcon,
                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                iconBackgroundColor = MaterialTheme.colorScheme.primaryContainer,
            )
        }

        item {
            BasePreference(
                title = sourceChannelLabel,
                summary = packageSummary,
                modifier = Modifier.background(cardSurface),
                icon = Icons.Outlined.FolderZip,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                iconBackgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                widget = if (item.fileSize.isNotEmpty()) {
                    {
                        MetricPillChip(
                            text = item.fileSize,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            tabular = true,
                        )
                    }
                } else {
                    null
                },
            )
        }

        if (item.securityUpdate.isNotEmpty()) {
            item {
                BasePreference(
                    title = stringResource(R.string.security_update),
                    summary = item.securityUpdate,
                    modifier = Modifier.background(cardSurface),
                    icon = Icons.Outlined.Security,
                )
            }
        }

        item {
            val installNoteText = if (item.installNote == R.string.list_major_upgrade_recovery_install) {
                stringResource(item.installNote, stringResource(R.string.brand_name))
            } else {
                stringResource(item.installNote)
            }
            BasePreference(
                title = installNoteText,
                summary = if (showsInstallInfo) {
                    stringResource(R.string.metered_warning_footnote)
                } else {
                    null
                },
                modifier = Modifier.background(cardSurface),
                icon = if (showsInstallInfo) Icons.Outlined.NetworkCheck else Icons.Outlined.Info,
            )
        }
    }
}

@Composable
private fun ChangelogSegmentedSection(changelogState: ChangelogState) {
    if (changelogState is ChangelogState.Idle) return
    val cardSurface = MaterialTheme.colorScheme.surfaceContainerHigh

    Column(verticalArrangement = Arrangement.spacedBy(PreferenceTokens.ItemSpacing)) {
        BasePreference(
            title = stringResource(R.string.changelog_view_all),
            modifier = Modifier.background(cardSurface),
            icon = Icons.Outlined.Description,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
            iconBackgroundColor = MaterialTheme.colorScheme.primaryContainer,
            position = PreferencePosition.Top,
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = preferenceShape(PreferencePosition.Bottom),
            color = cardSurface,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                when (changelogState) {
                    ChangelogState.Idle -> Unit
                    ChangelogState.Loading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ExpressiveMorphLoadingIndicator(
                                size = 32.dp,
                                contained = true,
                            )
                            Text(
                                text = stringResource(R.string.changelog_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    ChangelogState.Error -> Text(
                        text = stringResource(R.string.changelog_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )

                    is ChangelogState.Loaded -> if (changelogState.markdown.isEmpty()) {
                        Text(
                            text = stringResource(R.string.changelog_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        MarkdownText(
                            markdown = changelogState.markdown,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceStatusSegmentedGroup(
    showDeviceInfo: Boolean,
    maintainer: String?,
    lastCheckedTimestamp: Long,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val locale = remember(context, configuration.locales) { StringUtil.getCurrentLocale(context) }
    val is24Hour = DateFormat.is24HourFormat(context)
    val cardSurface = MaterialTheme.colorScheme.surfaceContainerHigh
    val securityPatch = remember(locale) {
        runCatching {
            StringUtil.formatSecurityPatchFullDate(context, DeviceInfoUtils.buildSecurityPatch)
        }.getOrDefault(DeviceInfoUtils.buildSecurityPatch)
    }
    val installedBuild = remember { DeviceInfoUtils.installedBuildDisplayVersion }
    val buildType = remember { DeviceInfoUtils.buildType }
    val lastCheckedDate = remember(lastCheckedTimestamp, locale) {
        if (lastCheckedTimestamp <= 0L) {
            ""
        } else {
            DateUtils.formatDateTime(
                context,
                lastCheckedTimestamp,
                DateUtils.FORMAT_SHOW_DATE or
                    DateUtils.FORMAT_ABBREV_MONTH or
                    DateUtils.FORMAT_NO_YEAR,
            )
        }
    }
    val lastCheckedTime = remember(lastCheckedTimestamp, locale, is24Hour) {
        if (lastCheckedTimestamp <= 0L) {
            ""
        } else {
            DateFormat.getTimeFormat(context).format(Date(lastCheckedTimestamp))
        }
    }

    PreferenceGroup {
        if (showDeviceInfo) {
            if (installedBuild.isNotEmpty()) {
                item {
                    BasePreference(
                        title = installedBuild,
                        summary = buildType.ifEmpty { null },
                        modifier = Modifier.background(cardSurface),
                        icon = SystemUpdateIcon,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        iconBackgroundColor = MaterialTheme.colorScheme.primaryContainer,
                    )
                }
            }
            item {
                BasePreference(
                    title = stringResource(R.string.header_android_version, DeviceInfoUtils.androidVersion),
                    summary = stringResource(R.string.header_security_update_full, securityPatch),
                    modifier = Modifier.background(cardSurface),
                    icon = Icons.Outlined.Android,
                )
            }
            if (!maintainer.isNullOrBlank()) {
                item {
                    BasePreference(
                        title = stringResource(R.string.maintainer_name, maintainer),
                        modifier = Modifier.background(cardSurface),
                        icon = Icons.Outlined.Person,
                    )
                }
            }
        }

        if (lastCheckedDate.isNotEmpty() && lastCheckedTime.isNotEmpty()) {
            item {
                BasePreference(
                    title = stringResource(R.string.header_last_check),
                    summary = lastCheckedDate,
                    modifier = Modifier.background(cardSurface),
                    icon = Icons.Outlined.History,
                    widget = {
                        Text(
                            text = lastCheckedTime,
                            style = MaterialTheme.typography.labelMediumEmphasized.withTabularNums(),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun CheckForUpdateFloatingBar(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = HorizontalPadding, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        ExpressiveToolbarPrimaryPill(
            label = stringResource(R.string.check_for_update),
            icon = Icons.Outlined.Refresh,
            enabled = enabled,
            onClick = onClick,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        )
    }
}

@Composable
private fun UpdateActionFloatingBar(
    item: UpdateItemState,
    onAction: (UpdateAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val primary = item.actions.primary
    val primaryLabel = when (primary.type) {
        UpdateActionType.START_DOWNLOAD -> stringResource(R.string.action_download_install)
        else -> primary.type.title(context)
    }
    val primaryIcon = when (primary.type) {
        UpdateActionType.START_DOWNLOAD -> Icons.Outlined.Download
        UpdateActionType.PAUSE_DOWNLOAD,
        UpdateActionType.PAUSE_INSTALL -> Icons.Outlined.Pause
        UpdateActionType.RESUME_DOWNLOAD,
        UpdateActionType.RESUME_INSTALL -> Icons.Outlined.PlayArrow
        UpdateActionType.START_INSTALL -> Icons.Outlined.SystemUpdateAlt
        UpdateActionType.REBOOT -> Icons.Outlined.RestartAlt
        UpdateActionType.OPEN_GUIDE -> Icons.Outlined.OpenInNew
        UpdateActionType.DELETE -> Icons.Outlined.Delete
        UpdateActionType.CANCEL_INSTALL,
        UpdateActionType.CANCEL_DOWNLOAD -> Icons.Outlined.Close
        else -> Icons.Outlined.Info
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = HorizontalPadding, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            item.actions.secondary?.let { secondary ->
                ExpressiveMorphButton(
                    onClick = { onAction(secondary) },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    enabled = secondary.enabled,
                    selected = false,
                    restingPreset = ExpressiveShapePreset.PILL,
                    pressedPreset = ExpressiveShapePreset.SQUIRCLE,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Text(text = secondary.type.title(context))
                }
            }

            ExpressiveToolbarPrimaryPill(
                label = primaryLabel,
                icon = primaryIcon,
                enabled = primary.enabled,
                onClick = { onAction(primary) },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            )
        }
    }
}

@Composable
private fun ExpressiveWordmark(modifier: Modifier = Modifier) {
    val brand = stringResource(R.string.brand_name)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val primary = MaterialTheme.colorScheme.primary
    val styledBrand = remember(brand, onSurface, primary) {
        buildAnnotatedString {
            if (brand.endsWith("OS") && brand.length > 2) {
                withStyle(SpanStyle(color = onSurface)) {
                    append(brand.dropLast(2))
                }
                withStyle(SpanStyle(color = primary)) {
                    append("OS")
                }
            } else {
                withStyle(SpanStyle(color = onSurface)) {
                    append(brand)
                }
            }
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = styledBrand,
            style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ScreenHeader(
    headline: String,
    centered: Boolean = false,
) {
    Text(
        text = headline,
        style = MaterialTheme.typography.displaySmallEmphasized,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SystemUpdateTopBar(
    onBackClick: () -> Unit,
    showCheckAction: Boolean,
    canCheckForUpdates: Boolean,
    onCheckClick: () -> Unit,
    onLocalUpdateClick: () -> Unit,
    onPreferencesClick: () -> Unit,
    showUpdaterIcon: Boolean,
    showLogo: Boolean,
    supportInfo: SupportInfo = SupportInfo(),
    updateOverflowActions: List<UpdateAction> = emptyList(),
    onUpdateAction: (UpdateAction) -> Unit = {},
) {
    val context = LocalContext.current
    val haptics = rememberExpressiveHaptics()
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = HorizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExpressiveBackButton(
            onClick = onBackClick,
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (showUpdaterIcon) {
                Icon(
                    imageVector = SystemUpdateIcon,
                    contentDescription = null,
                    modifier = Modifier.size(TopLogoHeight),
                    tint = MaterialTheme.colorScheme.primary,
                )
            } else if (showLogo) {
                ExpressiveWordmark(
                    modifier = Modifier
                        .widthIn(max = 180.dp)
                        .heightIn(min = 48.dp),
                )
            }
        }

        Box {
            FilledTonalIconButton(
                onClick = {
                    haptics.performStepTick()
                    menuExpanded = true
                },
                shape = IconButtonDefaults.smallRoundShape,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.menu_more_options),
                )
            }
            DropdownMenuPopup(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                val checkLabel = stringResource(R.string.check_for_update)
                val localUpdateLabel = stringResource(R.string.local_update_import)
                val preferencesLabel = stringResource(R.string.menu_preferences)
                val reportIssuesLabel = stringResource(R.string.report_issues)
                val supportLinks = listOf(
                    stringResource(R.string.support_forum) to supportInfo.forum,
                    stringResource(R.string.support_firmware) to supportInfo.firmware,
                    stringResource(R.string.support_donate) to supportInfo.paypal,
                ).mapNotNull { (label, url) ->
                    val safeUrl = url?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }
                        ?: return@mapNotNull null
                    label to safeUrl
                }
                val menuItems = buildList<Triple<String, Boolean, () -> Unit>> {
                    if (showCheckAction) {
                        add(
                            Triple(checkLabel, canCheckForUpdates) {
                                haptics.performConfirm()
                                menuExpanded = false
                                onCheckClick()
                            }
                        )
                    }
                    add(
                        Triple(localUpdateLabel, true) {
                            haptics.performStepTick()
                            menuExpanded = false
                            onLocalUpdateClick()
                        }
                    )
                    add(
                        Triple(preferencesLabel, true) {
                            haptics.performStepTick()
                            menuExpanded = false
                            onPreferencesClick()
                        }
                    )
                    add(
                        Triple(reportIssuesLabel, true) {
                            haptics.performStepTick()
                            menuExpanded = false
                            val url = context.getString(R.string.report_issue_url)
                            Utils.openHttpsUrl(context, url)
                        }
                    )
                    supportLinks.forEach { (label, safeUrl) ->
                        add(
                            Triple(label, true) {
                                haptics.performStepTick()
                                menuExpanded = false
                                Utils.openHttpsUrl(context, safeUrl)
                            }
                        )
                    }
                    updateOverflowActions.forEach { action ->
                        add(
                            Triple(action.type.title(context), action.enabled) {
                                haptics.performConfirm()
                                menuExpanded = false
                                onUpdateAction(action)
                            }
                        )
                    }
                }
                DropdownMenuGroup(
                    shapes = MenuDefaults.groupShape(index = 0, count = 1).copy(
                        shape = ExpressiveShapes.large,
                        inactiveShape = ExpressiveShapes.large,
                    ),
                ) {
                    menuItems.forEachIndexed { index, (label, itemEnabled, itemOnClick) ->
                        DropdownMenuItem(
                            selected = false,
                            text = { Text(label) },
                            enabled = itemEnabled,
                            shapes = MenuDefaults.itemShape(
                                index = index,
                                count = menuItems.size,
                            ),
                            onClick = itemOnClick,
                        )
                    }
                }
            }
        }
    }
}

@UiModePreviews
@Composable
private fun SystemUpdateScreenUpToDatePreview() {
    AxionTheme {
        SystemUpdateScreen(
            headline = "Your system is up to date",
            supportingText = null,
            isBusy = false,
            canCheckForUpdates = true,
            showDeviceInfo = true,
            lastCheckedTimestamp = 1_754_000_000_000L,
            onBackClick = {},
            onCheckClick = {},
            onLocalUpdateClick = {},
            onPreferencesClick = {},
        )
    }
}

@UiModePreviews
@Composable
private fun SystemUpdateScreenCheckingPreview() {
    AxionTheme {
        SystemUpdateScreen(
            headline = "Checking for update…",
            supportingText = null,
            isBusy = true,
            canCheckForUpdates = false,
            showDeviceInfo = false,
            lastCheckedTimestamp = 0L,
            onBackClick = {},
            onCheckClick = {},
            onLocalUpdateClick = {},
            onPreferencesClick = {},
        )
    }
}
