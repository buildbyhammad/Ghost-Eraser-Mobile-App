package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.local.ColabConnectionState
import com.example.data.local.StudioBackendStatus
import com.example.data.remote.ColabCommandProvider
import com.example.data.remote.ColabLinkParser
import com.example.ui.theme.AlertContainer
import com.example.ui.theme.AlertCoral
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.LiquidCrimson
import com.example.ui.theme.MaroonHairline
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.MutedMauve
import com.example.ui.theme.ObsidianNoir
import com.example.ui.theme.OnCrimson
import com.example.ui.theme.RoseBlush
import com.example.ui.theme.SmokedMaroon
import com.example.ui.theme.SoftEmerald
import com.example.ui.theme.WarmPorcelain
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColabConnectSheet(
    backendStatus: StudioBackendStatus,
    isConnecting: Boolean,
    isTestingConnection: Boolean,
    testResultMessage: String?,
    testIsError: Boolean,
    onRunInColab: (String) -> Unit,
    onCopyCommandDone: () -> Unit,
    onTestConnection: () -> Unit,
    onConnectTunnel: (url: String, key: String) -> Unit,
    onDisconnect: () -> Unit,
    onSaveNotebookUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var notebookInput by remember(backendStatus.notebookUrl) { mutableStateOf(backendStatus.notebookUrl) }
    var editingNotebook by remember(backendStatus.hasNotebookLink) { mutableStateOf(!backendStatus.hasNotebookLink) }
    var showManualVerify by remember { mutableStateOf(false) }
    var tunnelInput by remember(backendStatus.activeTunnelUrl) { mutableStateOf(backendStatus.activeTunnelUrl) }
    var sessionKeyInput by remember(backendStatus.activeSessionKey) { mutableStateOf(backendStatus.activeSessionKey) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var lastAutoClip by remember { mutableStateOf("") }
    val latestIsOnline by rememberUpdatedState(backendStatus.isOnline)
    val latestIsConnecting by rememberUpdatedState(isConnecting)
    val latestOnConnect by rememberUpdatedState(onConnectTunnel)

    fun tryAutoConnectFromClipboard() {
        if (latestIsOnline || latestIsConnecting) return
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (clip.isBlank() || clip == lastAutoClip) return
        val looksLikeConnectLink = clip.startsWith("ghosteraser://connect?", ignoreCase = true) ||
            clip.startsWith("intent://connect?", ignoreCase = true) ||
            (clip.startsWith("https://", ignoreCase = true) && clip.contains("/connect?key=", ignoreCase = true))
        if (looksLikeConnectLink) {
            val parsed = ColabLinkParser.parse(clip)
            if (parsed != null && parsed.sessionKey.isNotBlank()) {
                lastAutoClip = clip
                latestOnConnect(parsed.tunnelUrl, parsed.sessionKey)
            }
        }
    }

    // Auto-detect copied Colab Connect Link on open AND whenever returning from Chrome/Colab
    LaunchedEffect(Unit) {
        tryAutoConnectFromClipboard()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tryAutoConnectFromClipboard()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun copyCommandToClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val command = ColabCommandProvider.commandForNotebook(backendStatus.notebookUrl)
        clipboard.setPrimaryClip(ClipData.newPlainText("GhostEraser Colab Command", command))
        onCopyCommandDone()
    }

    val stateColor = when (backendStatus.connectionState) {
        ColabConnectionState.CONNECTED -> SoftEmerald
        ColabConnectionState.CONNECTING -> ChampagneGold
        ColabConnectionState.ERROR -> AlertCoral
        ColabConnectionState.DISCONNECTED -> MutedMauve
    }

    val stateIcon = when (backendStatus.connectionState) {
        ColabConnectionState.CONNECTED -> Icons.Rounded.CloudDone
        ColabConnectionState.CONNECTING -> Icons.Rounded.CloudQueue
        ColabConnectionState.ERROR -> Icons.Rounded.CloudOff
        ColabConnectionState.DISCONNECTED -> Icons.Rounded.CloudQueue
    }

    val stateTitle = when (backendStatus.connectionState) {
        ColabConnectionState.CONNECTED -> "Connected · ${backendStatus.hardwareLabel}"
        ColabConnectionState.CONNECTING -> "Connecting..."
        ColabConnectionState.ERROR -> "Connection Error"
        ColabConnectionState.DISCONNECTED -> "Not Connected"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SmokedMaroon,
        contentColor = WarmPorcelain,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Minimal Header with Live State Icon
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(stateColor.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isConnecting || isTestingConnection || backendStatus.connectionState == ColabConnectionState.CONNECTING) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ChampagneGold, strokeWidth = 2.dp)
                        } else {
                            Icon(stateIcon, contentDescription = null, tint = stateColor, modifier = Modifier.size(22.dp))
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Google Colab",
                            style = MaterialTheme.typography.titleLarge,
                            color = WarmPorcelain
                        )
                        Text(
                            text = stateTitle,
                            style = MonoBadgeStyle,
                            color = stateColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (backendStatus.hasNotebookLink && !editingNotebook) {
                    IconButton(
                        onClick = { editingNotebook = true },
                        modifier = Modifier.testTag("colab_edit_notebook_button")
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit notebook link", tint = RoseBlush, modifier = Modifier.size(19.dp))
                    }
                }
            }

            // Inline Feedback Banner (Clean Error Handling or Live Test Result)
            val feedbackMessage = testResultMessage ?: backendStatus.lastError
            val isFeedbackError = if (testResultMessage != null) testIsError else backendStatus.lastError != null
            if (!feedbackMessage.isNullOrBlank()) {
                Surface(
                    color = if (isFeedbackError) AlertContainer else EmeraldContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, (if (isFeedbackError) AlertCoral else SoftEmerald).copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (isFeedbackError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (isFeedbackError) AlertCoral else SoftEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = feedbackMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isFeedbackError) AlertCoral else SoftEmerald
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = editingNotebook || !backendStatus.hasNotebookLink,
                label = "colabStepTransition"
            ) { needsNotebookLink ->
                if (needsNotebookLink) {
                    // STEP 1: ONLY the Notebook Link input + Save button
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        GlassTextFieldRow(
                            value = notebookInput,
                            onValueChange = { notebookInput = it },
                            placeholder = "Paste Colab notebook link",
                            leadingIcon = Icons.Rounded.Link,
                            trailingAction = {
                                IconButton(
                                    onClick = {
                                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                        if (clip.isNotBlank()) notebookInput = clip.trim()
                                    },
                                    modifier = Modifier.testTag("colab_paste_notebook_button")
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste link", tint = ChampagneGold, modifier = Modifier.size(18.dp))
                                }
                            },
                            fieldTestTag = "colab_notebook_url_input"
                        )

                        LiquidGlassPrimaryButton(
                            onClick = {
                                onSaveNotebookUrl(notebookInput)
                                if (notebookInput.trim().startsWith("https://")) {
                                    editingNotebook = false
                                }
                            },
                            enabled = notebookInput.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("colab_save_notebook_button")
                        ) {
                            Text(
                                text = "Save Notebook Link",
                                style = MaterialTheme.typography.titleSmall,
                                color = OnCrimson,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else {
                    // STEP 2: Run in Colab + Copy Command + Manual Test Connection + Auto-Verify
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (backendStatus.isOnline) {
                            Surface(
                                color = EmeraldContainer,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, SoftEmerald.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = SoftEmerald, modifier = Modifier.size(22.dp))
                                        Column {
                                            Text("Connected", style = MaterialTheme.typography.titleSmall, color = SoftEmerald)
                                            Text(
                                                text = if (backendStatus.lastLatencyMs > 0) {
                                                    "${backendStatus.hardwareLabel} · ${backendStatus.lastLatencyMs}ms"
                                                } else {
                                                    backendStatus.hardwareLabel
                                                },
                                                style = MonoBadgeStyle,
                                                color = WarmPorcelain.copy(alpha = 0.85f)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = onDisconnect,
                                        modifier = Modifier.testTag("colab_disconnect_button")
                                    ) {
                                        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Disconnect Colab", tint = AlertCoral)
                                    }
                                }
                            }
                        }

                        // Primary CTA: Run in Colab (copies command + opens saved notebook in browser)
                        LiquidGlassPrimaryButton(
                            onClick = {
                                copyCommandToClipboard()
                                onRunInColab(ColabCommandProvider.resolveColabLaunchUrl(backendStatus.notebookUrl))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("colab_open_browser_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Run in Colab",
                                style = MaterialTheme.typography.titleSmall,
                                color = OnCrimson,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        // Secondary Actions Row: Subtle Copy Command + Manual Test Connection
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LiquidGlassCard(
                                cornerRadius = 50.dp,
                                elevated = false,
                                onClick = { copyCommandToClipboard() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("colab_copy_command_button")
                            ) {
                                Row(
                                    modifier = Modifier.align(Alignment.Center),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = RoseBlush, modifier = Modifier.size(16.dp))
                                    Text("Copy Command", style = MaterialTheme.typography.labelLarge, color = WarmPorcelain)
                                }
                            }

                            LiquidGlassCard(
                                cornerRadius = 50.dp,
                                elevated = false,
                                accentTint = if (backendStatus.isOnline) SoftEmerald else ChampagneGold,
                                enabled = !isTestingConnection && !isConnecting,
                                onClick = onTestConnection,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("colab_test_connection_button")
                            ) {
                                Row(
                                    modifier = Modifier.align(Alignment.Center),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isTestingConnection) {
                                        CircularProgressIndicator(modifier = Modifier.size(15.dp), color = ChampagneGold, strokeWidth = 2.dp)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.NetworkCheck,
                                            contentDescription = null,
                                            tint = if (backendStatus.isOnline) SoftEmerald else ChampagneGold,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                    Text(
                                        text = if (isTestingConnection) "Testing..." else "Test",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = WarmPorcelain
                                    )
                                }
                            }
                        }

                        // Minimal Manual Link Toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Paste command once in Colab cell & tap Run ▶",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedMauve,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { showManualVerify = !showManualVerify },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("colab_toggle_verify_button")
                            ) {
                                Text(
                                    text = if (showManualVerify) "Hide" else "Verify Link",
                                    color = ChampagneGold
                                )
                            }
                        }

                        if (showManualVerify) {
                            LiquidGlassCard(
                                cornerRadius = 18.dp,
                                elevated = true,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    GlassTextFieldRow(
                                        value = tunnelInput,
                                        onValueChange = { tunnelInput = it },
                                        placeholder = "Paste Connect Link or Tunnel URL",
                                        leadingIcon = Icons.Rounded.Link,
                                        trailingAction = {
                                            IconButton(
                                                onClick = {
                                                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    val clip = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                                    if (clip.isNotBlank()) tunnelInput = clip.trim()
                                                },
                                                modifier = Modifier.testTag("colab_paste_url_button")
                                            ) {
                                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste tunnel URL", tint = RoseBlush, modifier = Modifier.size(18.dp))
                                            }
                                        },
                                        fieldTestTag = "colab_tunnel_url_input"
                                    )
                                    val parsedInput = remember(tunnelInput) { ColabLinkParser.parse(tunnelInput) }
                                    if (parsedInput?.sessionKey.isNullOrBlank()) {
                                        GlassTextFieldRow(
                                            value = sessionKeyInput,
                                            onValueChange = { sessionKeyInput = it },
                                            placeholder = "Session key",
                                            leadingIcon = Icons.Rounded.Key,
                                            trailingAction = null,
                                            fieldTestTag = "colab_session_key_input"
                                        )
                                    }
                                    LiquidGlassPrimaryButton(
                                        onClick = { onConnectTunnel(tunnelInput, sessionKeyInput) },
                                        enabled = !isConnecting && tunnelInput.isNotBlank(),
                                        height = 48.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("colab_connect_now_button")
                                    ) {
                                        if (isConnecting) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = OnCrimson, strokeWidth = 2.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Text("Connecting...", style = MaterialTheme.typography.labelLarge, color = OnCrimson)
                                        } else {
                                            Text("Verify & Connect", style = MaterialTheme.typography.labelLarge, color = OnCrimson, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassTextFieldRow(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    trailingAction: (@Composable () -> Unit)?,
    fieldTestTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ObsidianNoir.copy(alpha = 0.72f))
            .padding(start = 14.dp, end = if (trailingAction != null) 4.dp else 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(leadingIcon, contentDescription = null, tint = MutedMauve, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 11.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedMauve,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = WarmPorcelain),
                cursorBrush = SolidColor(LiquidCrimson),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(fieldTestTag)
            )
        }
        trailingAction?.invoke()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanedExportSheet(
    exportedFile: File,
    savedToGallery: Boolean,
    onShareFile: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SmokedMaroon,
        contentColor = WarmPorcelain,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                color = EmeraldContainer,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, SoftEmerald.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SoftEmerald, modifier = Modifier.size(26.dp))
                    Column {
                        Text(
                            text = if (savedToGallery) "Saved to Ghosteraser Cleaned" else "Cleaned Video Ready",
                            style = MaterialTheme.typography.titleMedium,
                            color = SoftEmerald
                        )
                        Text(
                            text = "Movies/Ghosteraser Cleaned",
                            style = MonoBadgeStyle,
                            color = WarmPorcelain.copy(alpha = 0.78f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LiquidGlassPrimaryButton(
                    onClick = { onShareFile(exportedFile) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("share_exported_video_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = OnCrimson, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_share_video), color = OnCrimson, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(1.dp, MaroonHairline),
                    shape = CircleShape,
                    modifier = Modifier.height(52.dp)
                ) {
                    Text("Done", color = WarmPorcelain)
                }
            }
        }
    }
}
