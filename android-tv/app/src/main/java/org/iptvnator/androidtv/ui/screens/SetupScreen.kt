package org.iptvnator.androidtv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import org.iptvnator.androidtv.core.model.ConnectionState
import org.iptvnator.androidtv.ui.components.TvActionButton
import org.iptvnator.androidtv.ui.components.TvFocusableCard
import org.iptvnator.androidtv.ui.components.TvTextInputDialog
import org.iptvnator.androidtv.ui.components.redactErrorMessage
import org.iptvnator.androidtv.ui.components.redactUrlForUi
import org.iptvnator.androidtv.ui.theme.LocalTvPalette

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SetupScreen(
    initialServerUrl: String,
    initialAccessToken: String,
    connectionState: ConnectionState,
    onConnect: (serverUrl: String, accessToken: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    var serverUrl by remember(initialServerUrl) { mutableStateOf(initialServerUrl) }
    var accessToken by remember(initialAccessToken) { mutableStateOf(initialAccessToken) }
    var editingField by remember { mutableStateOf<SetupField?>(null) }
    var hadDialogOpen by remember { mutableStateOf(false) }

    val urlFocus = remember { FocusRequester() }
    val connectFocus = remember { FocusRequester() }

    val isConnecting = connectionState is ConnectionState.Connecting
    val canConnect = !isConnecting && serverUrl.isNotBlank()
    val errorText = (connectionState as? ConnectionState.Error)?.message

    LaunchedEffect(Unit) {
        withFrameNanos { }
        val target = if (serverUrl.isNotBlank()) connectFocus else urlFocus
        runCatching { target.requestFocus() }
    }

    LaunchedEffect(editingField, serverUrl) {
        if (editingField != null) {
            hadDialogOpen = true
        } else if (hadDialogOpen) {
            hadDialogOpen = false
            withFrameNanos { }
            withFrameNanos { }
            val target = if (serverUrl.isNotBlank() && !isConnecting) connectFocus else urlFocus
            runCatching { target.requestFocus() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(palette.surfaceElevated, palette.background)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(640.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(palette.surface)
                .border(1.dp, palette.borderSubtle, RoundedCornerShape(20.dp))
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LiveTv,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Column {
                    Text(
                        text = "IPTVnator TV",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Connect to your self-hosted IPTVnator server",
                        fontSize = 15.sp,
                        color = palette.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            SetupFieldRow(
                label = "Server URL",
                value = if (serverUrl.isBlank()) "http://192.168.1.100:4333" else redactUrlForUi(serverUrl),
                isPlaceholder = serverUrl.isBlank(),
                icon = Icons.Rounded.Link,
                modifier = Modifier.focusRequester(urlFocus),
                onClick = { editingField = SetupField.SERVER_URL }
            )

            SetupFieldRow(
                label = "Access Token (Optional)",
                value = if (accessToken.isBlank()) "Not set" else "••••••••••••",
                isPlaceholder = accessToken.isBlank(),
                icon = Icons.Rounded.Key,
                onClick = { editingField = SetupField.ACCESS_TOKEN }
            )

            if (!errorText.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.danger.copy(alpha = 0.14f))
                        .border(1.dp, palette.danger.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = redactErrorMessage(errorText),
                        fontSize = 14.sp,
                        color = palette.danger
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isConnecting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = palette.accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Connecting to server…",
                            fontSize = 14.sp,
                            color = palette.textSecondary
                        )
                    }
                } else {
                    Text(
                        text = "Press OK on a field to edit with remote",
                        fontSize = 13.sp,
                        color = palette.textMuted
                    )
                }
                TvActionButton(
                    label = if (isConnecting) "Connecting…" else "Connect",
                    icon = Icons.Rounded.PlayArrow,
                    primary = canConnect,
                    enabled = canConnect,
                    onClick = { onConnect(serverUrl.trim(), accessToken.trim()) },
                    modifier = Modifier
                        .focusRequester(connectFocus)
                        .focusProperties { canFocus = canConnect }
                )
            }
        }
    }

    when (editingField) {
        SetupField.SERVER_URL -> TvTextInputDialog(
            title = "Server URL",
            initialValue = serverUrl,
            placeholder = "http://192.168.1.100:4333",
            helperText = "Enter the HTTP/HTTPS address of your IPTVnator server.",
            quickSuggestions = listOf("http://192.168.1.100:4333", "http://10.0.2.2:14333"),
            onConfirm = {
                serverUrl = it
                editingField = null
            },
            onDismiss = { editingField = null }
        )

        SetupField.ACCESS_TOKEN -> TvTextInputDialog(
            title = "Access Token",
            initialValue = accessToken,
            placeholder = "Leave empty if auth is disabled",
            isSecret = true,
            onConfirm = {
                accessToken = it
                editingField = null
            },
            onDismiss = { editingField = null }
        )

        null -> Unit
    }
}

private enum class SetupField { SERVER_URL, ACCESS_TOKEN }

@Composable
private fun SetupFieldRow(
    label: String,
    value: String,
    isPlaceholder: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    TvFocusableCard(
        onClick = onClick,
        focusedScale = 1.02f,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = label, fontSize = 13.sp, color = palette.textMuted)
                Text(
                    text = value,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isPlaceholder) palette.textMuted else palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = "Edit $label",
                tint = palette.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
