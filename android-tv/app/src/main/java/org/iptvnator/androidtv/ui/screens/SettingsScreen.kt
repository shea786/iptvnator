package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.distinctUntilChanged
import org.iptvnator.androidtv.core.model.AppSettings
import org.iptvnator.androidtv.core.model.ConnectionState
import org.iptvnator.androidtv.core.model.PlayerBackend
import org.iptvnator.androidtv.core.model.ProfileInfo
import org.iptvnator.androidtv.core.model.SourceSummary
import org.iptvnator.androidtv.core.model.StreamFormat
import org.iptvnator.androidtv.core.model.TvThemeId
import org.iptvnator.androidtv.core.model.VideoAspect
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvBadge
import org.iptvnator.androidtv.ui.components.TvChip
import org.iptvnator.androidtv.ui.components.TvFocusableCard
import org.iptvnator.androidtv.ui.components.TvSectionHeader
import org.iptvnator.androidtv.ui.components.TvTextInputDialog
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.components.redactUrlForUi
import org.iptvnator.androidtv.ui.state.TvAppViewModel
import org.iptvnator.androidtv.ui.theme.LocalTvPalette
import org.iptvnator.androidtv.ui.theme.tvPaletteFor

@Composable
fun SettingsScreen(
    settings: AppSettings,
    connectionState: ConnectionState,
    sources: List<SourceSummary>,
    profiles: List<ProfileInfo>,
    appVersion: String,
    viewModel: TvAppViewModel,
    focusRestoreToken: Int,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onConnect: (serverUrl: String, accessToken: String) -> Unit,
    onDisconnect: () -> Unit,
    onSelectProfile: (profileId: String, pin: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val savedScroll = remember { viewModel.getScrollPosition(TvAppViewModel.KEY_SETTINGS) }
    val listState = rememberLazyListState(savedScroll.index, savedScroll.offset)
    val serverUrlFocus = remember { FocusRequester() }
    var lastHandledToken by remember { mutableIntStateOf(0) }
    var editingUrl by remember { mutableStateOf(false) }
    var editingToken by remember { mutableStateOf(false) }
    var pinProfile by remember { mutableStateOf<ProfileInfo?>(null) }

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) -> viewModel.saveScrollPosition(TvAppViewModel.KEY_SETTINGS, idx, off) }
    }

    LaunchedEffect(focusRestoreToken) {
        if (focusRestoreToken > lastHandledToken) {
            listState.scrollToItem(0)
            withFrameNanos { }
            withFrameNanos { }
            runCatching { serverUrlFocus.requestFocus() }
            lastHandledToken = focusRestoreToken
        }
    }

    val connected = connectionState as? ConnectionState.Connected
    val connecting = connectionState is ConnectionState.Connecting
    val connError = (connectionState as? ConnectionState.Error)?.message

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "header") { TvSectionHeader(title = "Settings") }

        item(key = "server") {
            SettingsSectionCard(
                title = "Server Connection",
                subtitle = "Self-hosted IPTVnator endpoint and active playlist"
            ) {
                val statusColor = when (connectionState) {
                    is ConnectionState.Connected -> palette.success
                    is ConnectionState.Connecting -> palette.warning
                    is ConnectionState.Error -> palette.danger
                    ConnectionState.Disconnected -> palette.textMuted
                }
                val statusText = when (connectionState) {
                    is ConnectionState.Connected -> {
                        val title = connectionState.activeSource?.title?.ifBlank { "No active source" } ?: "No active source"
                        "Connected · $title"
                    }
                    is ConnectionState.Connecting -> "Connecting to ${redactUrlForUi(connectionState.serverUrl)}…"
                    is ConnectionState.Error -> "Error: ${redactErrorMessage(connError)}"
                    ConnectionState.Disconnected -> "Disconnected"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(statusColor.copy(alpha = 0.12f))
                        .border(1.dp, statusColor.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(statusColor))
                    Text(text = statusText, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                }

                SettingsValueRow(
                    label = "Server URL",
                    value = settings.serverUrl.ifBlank { "Not configured" }.let(::redactUrlForUi),
                    onClick = { editingUrl = true },
                    modifier = Modifier.focusRequester(serverUrlFocus)
                )
                SettingsValueRow(
                    label = "Access Token",
                    value = if (settings.accessToken.isBlank()) "Not set" else "••••••••••••",
                    onClick = { editingToken = true }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvActionButton(
                        label = if (connecting) "Connecting…" else "Test & Connect",
                        icon = Icons.Rounded.Sync,
                        primary = true,
                        enabled = !connecting && settings.serverUrl.isNotBlank(),
                        onClick = { onConnect(settings.serverUrl, settings.accessToken) }
                    )
                    TvActionButton(
                        label = "Disconnect",
                        icon = Icons.Rounded.LinkOff,
                        danger = true,
                        onClick = onDisconnect
                    )
                }
                if (sources.size > 1) {
                    SettingsChipRow("Active Source") {
                        items(sources, key = { it.id }) { source ->
                            TvChip(
                                label = source.title.ifBlank { source.id },
                                selected = settings.activeSourceId == source.id,
                                onClick = {
                                    onUpdateSettings { it.copy(activeSourceId = source.id) }
                                }
                            )
                        }
                    }
                }
                if (profiles.isNotEmpty()) {
                    SettingsChipRow("Profile") {
                        items(profiles, key = { it.id }) { profile ->
                            TvChip(
                                label = if (profile.kids) "${profile.name} (Kids)" else profile.name,
                                selected = settings.activeProfileId == profile.id,
                                onClick = {
                                    if (profile.hasPin) pinProfile = profile
                                    else onSelectProfile(profile.id, null)
                                }
                            )
                        }
                    }
                }
            }
        }

        item(key = "playback") {
            SettingsSectionCard(
                title = "Playback",
                subtitle = "Player engine, stream format, and video scaling"
            ) {
                SettingsChipRow("Player Backend") {
                    items(PlayerBackend.entries, key = { it.name }) { backend ->
                        TvChip(
                            label = backend.label,
                            selected = settings.playerBackend == backend,
                            onClick = { onUpdateSettings { it.copy(playerBackend = backend) } }
                        )
                    }
                }
                SettingsChipRow("Live Stream Format") {
                    items(StreamFormat.entries, key = { it.name }) { fmt ->
                        TvChip(
                            label = fmt.label,
                            selected = settings.streamFormat == fmt,
                            onClick = { onUpdateSettings { it.copy(streamFormat = fmt) } }
                        )
                    }
                }
                SettingsToggleRow(
                    label = "Auto-fallback HLS ↔ MPEG-TS",
                    description = "Automatically retry live channels using the alternate format if playback fails.",
                    checked = settings.autoFallbackFormat,
                    onToggle = { onUpdateSettings { it.copy(autoFallbackFormat = !it.autoFallbackFormat) } }
                )
                SettingsChipRow("Aspect Ratio") {
                    items(VideoAspect.entries, key = { it.name }) { aspect ->
                        TvChip(
                            label = aspect.label,
                            selected = settings.videoAspect == aspect,
                            onClick = { onUpdateSettings { it.copy(videoAspect = aspect) } }
                        )
                    }
                }
            }
        }

        item(key = "appearance") {
            SettingsSectionCard(
                title = "Appearance",
                subtitle = "High-contrast 10-foot dark themes"
            ) {
                SettingsChipRow("Color Theme") {
                    items(TvThemeId.entries, key = { it.name }) { themeId ->
                        TvChip(
                            label = themeId.label,
                            selected = settings.themeId == themeId,
                            dotColor = tvPaletteFor(themeId).accent,
                            onClick = { onUpdateSettings { it.copy(themeId = themeId) } }
                        )
                    }
                }
            }
        }

        item(key = "about") {
            TvFocusableCard(onClick = {}, focusedScale = 1.01f, modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("About & Diagnostics", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    Text("IPTVnator TV · Version $appVersion", fontSize = 15.sp, color = palette.textSecondary)
                    if (connected != null) {
                        Text(
                            text = "Instance ID: ${connected.instance.instanceId} · API v${connected.instance.apiVersion} · Auth: ${connected.instance.auth}",
                            fontSize = 14.sp,
                            color = palette.textMuted
                        )
                        if (connected.instance.capabilities.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                connected.instance.capabilities.take(4).forEach { cap ->
                                    TvBadge(cap, background = palette.surfaceElevated, contentColor = palette.textSecondary)
                                }
                            }
                        }
                    } else {
                        Text("No active server instance diagnostics.", fontSize = 14.sp, color = palette.textMuted)
                    }
                }
            }
        }
    }

    if (editingUrl) {
        TvTextInputDialog(
            title = "Server URL",
            initialValue = settings.serverUrl,
            placeholder = "http://192.168.1.100:4333",
            quickSuggestions = listOf("http://192.168.1.100:4333", "http://10.0.2.2:14333"),
            onConfirm = { newUrl ->
                if (newUrl.isBlank()) {
                    onDisconnect()
                } else {
                    onUpdateSettings { it.copy(serverUrl = newUrl) }
                }
                editingUrl = false
            },
            onDismiss = { editingUrl = false }
        )
    }
    if (editingToken) {
        TvTextInputDialog(
            title = "Access Token",
            initialValue = settings.accessToken,
            placeholder = "Leave empty if auth is disabled",
            isSecret = true,
            onConfirm = { newToken ->
                onUpdateSettings { it.copy(accessToken = newToken) }
                editingToken = false
            },
            onDismiss = { editingToken = false }
        )
    }
    pinProfile?.let { profile ->
        TvTextInputDialog(
            title = "Enter PIN for ${profile.name}",
            initialValue = "",
            placeholder = "PIN",
            confirmLabel = "Unlock",
            isSecret = true,
            onConfirm = { pin ->
                onSelectProfile(profile.id, pin)
                pinProfile = null
            },
            onDismiss = { pinProfile = null }
        )
    }
}
