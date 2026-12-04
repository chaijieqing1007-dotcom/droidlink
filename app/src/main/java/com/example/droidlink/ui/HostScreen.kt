package com.example.droidlink.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.droidlink.R
import com.example.droidlink.data.HostConnectionPhase
import com.example.droidlink.data.HostServiceState
import com.example.droidlink.data.SignalingMode
import com.example.droidlink.shizuku.ShizukuStatus
import com.example.droidlink.ui.theme.AmberWarning
import com.example.droidlink.ui.theme.EmeraldActive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostScreen(
    signalingMode: SignalingMode,
    wsUrl: String,
    roomId: String,
    pin: String,
    isAccessibilityEnabled: Boolean,
    isAccessibilityEnabledInSettings: Boolean,
    isOverlayPermissionGranted: Boolean,
    isBatteryOptimizationIgnored: Boolean,
    shizukuStatus: ShizukuStatus,
    nodeClickCompatMode: Boolean,
    hostState: HostServiceState,
    debugLogs: List<String>,
    onSignalingModeChange: (SignalingMode) -> Unit,
    onWsUrlChange: (String) -> Unit,
    onRoomIdChange: (String) -> Unit,
    onPinChange: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onNodeClickCompatModeChange: (Boolean) -> Unit,
    onRunAccessibilitySelfTest: (Float, Float, (Boolean, String) -> Unit) -> Unit,
    onRunAccessibilitySelfTestNodeClick: (Float, Float, (Boolean, String) -> Unit) -> Unit,
    onOpenShizukuApp: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onRebindShizuku: () -> Unit,
    onRefreshShizuku: () -> Unit,
    onRunShizukuSelfTest: (Float, Float, (Boolean, String) -> Unit) -> Unit,
    onClearDebugLogs: () -> Unit,
    onStartHost: () -> Unit,
    onStopHost: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pinVisible by rememberSaveable { mutableStateOf(false) }
    var showAccessibilityPrompt by rememberSaveable { mutableStateOf(false) }

    if (showAccessibilityPrompt) {
        AlertDialog(
            onDismissRequest = { showAccessibilityPrompt = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = AmberWarning
                )
            },
            title = { Text(stringResource(R.string.accessibility_start_dialog_title)) },
            text = {
                Text(
                    text = stringResource(
                        if (isAccessibilityEnabledInSettings) {
                            R.string.accessibility_unbound_hint
                        } else {
                            R.string.accessibility_start_dialog_body
                        }
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAccessibilityPrompt = false
                        onOpenAccessibilitySettings()
                    },
                    modifier = Modifier.testTag("dialog_enable_accessibility_button")
                ) {
                    Text(stringResource(R.string.btn_open_accessibility_settings))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAccessibilityPrompt = false
                        onStartHost()
                    },
                    modifier = Modifier.testTag("dialog_stream_view_only_button")
                ) {
                    Text(stringResource(R.string.btn_stream_view_only))
                }
            }
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            HostHeroBanner(hostState = hostState)

            ShizukuTouchCard(
                status = shizukuStatus,
                onOpenShizukuApp = onOpenShizukuApp,
                onRequestPermission = onRequestShizukuPermission,
                onRebind = onRebindShizuku,
                onRefresh = onRefreshShizuku,
                onRunSelfTest = onRunShizukuSelfTest
            )

            AccessibilityStatusCard(
                isEnabled = isAccessibilityEnabled,
                isEnabledInSettings = isAccessibilityEnabledInSettings,
                nodeClickCompatMode = nodeClickCompatMode,
                onOpenSettings = onOpenAccessibilitySettings,
                onNodeClickCompatModeChange = onNodeClickCompatModeChange,
                onRunSelfTest = onRunAccessibilitySelfTest,
                onRunSelfTestNodeClick = onRunAccessibilitySelfTestNodeClick
            )

            OverlayPermissionCard(
                isGranted = isOverlayPermissionGranted,
                isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                onOpenOverlaySettings = onOpenOverlaySettings,
                onOpenAppSettings = onOpenAppSettings
            )

            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.signaling_mode_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SegmentedButton(
                            selected = signalingMode == SignalingMode.FIREBASE_CLOUD,
                            onClick = { onSignalingModeChange(SignalingMode.FIREBASE_CLOUD) },
                            enabled = !hostState.isRunning,
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier.testTag("host_mode_firebase")
                        ) {
                            Text(
                                text = stringResource(R.string.mode_firebase_cloud),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        SegmentedButton(
                            selected = signalingMode == SignalingMode.CUSTOM_WS,
                            onClick = { onSignalingModeChange(SignalingMode.CUSTOM_WS) },
                            enabled = !hostState.isRunning,
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            modifier = Modifier.testTag("host_mode_custom_ws")
                        ) {
                            Text(
                                text = stringResource(R.string.mode_custom_ws),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    AnimatedVisibility(visible = signalingMode == SignalingMode.FIREBASE_CLOUD) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudQueue,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.cloud_signaling_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = signalingMode == SignalingMode.CUSTOM_WS) {
                        OutlinedTextField(
                            value = wsUrl,
                            onValueChange = onWsUrlChange,
                            enabled = !hostState.isRunning,
                            label = { Text(stringResource(R.string.label_ws_url)) },
                            leadingIcon = {
                                Icon(Icons.Default.Link, contentDescription = null)
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("host_ws_url_input")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = roomId,
                            onValueChange = onRoomIdChange,
                            enabled = !hostState.isRunning,
                            label = { Text(stringResource(R.string.label_room_id)) },
                            leadingIcon = {
                                Icon(Icons.Default.Tag, contentDescription = null)
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("host_room_id_input")
                        )

                        OutlinedTextField(
                            value = pin,
                            onValueChange = onPinChange,
                            enabled = !hostState.isRunning,
                            label = { Text(stringResource(R.string.label_room_pin)) },
                            leadingIcon = {
                                Icon(Icons.Default.Lock, contentDescription = null)
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { pinVisible = !pinVisible },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = if (pinVisible) {
                                            Icons.Default.VisibilityOff
                                        } else {
                                            Icons.Default.Visibility
                                        },
                                        contentDescription = if (pinVisible) "Hide PIN" else "Show PIN"
                                    )
                                }
                            },
                            visualTransformation = if (pinVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("host_pin_input")
                        )
                    }
                }
            }

            AnimatedVisibility(visible = hostState.errorMessage != null) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = "Error",
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = hostState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            AnimatedVisibility(visible = hostState.isRunning && !shizukuStatus.isReady && !isAccessibilityEnabled) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = AmberWarning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("host_accessibility_warning_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = "Warning",
                            tint = AmberWarning
                        )
                        Text(
                            text = stringResource(
                                if (isAccessibilityEnabledInSettings) {
                                    R.string.accessibility_unbound_hint
                                } else {
                                    R.string.accessibility_running_warning
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            AnimatedVisibility(visible = hostState.isRunning && hostState.commandCount > 0) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.TouchApp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = hostState.lastCommandLabel ?: "Remote gesture",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "${hostState.commandCount} cmds",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        if (shizukuStatus.isReady || isAccessibilityEnabled) {
                            onStartHost()
                        } else {
                            showAccessibilityPrompt = true
                        }
                    },
                    enabled = !hostState.isRunning,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("start_host_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.btn_start_host),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                FilledTonalButton(
                    onClick = onStopHost,
                    enabled = hostState.isRunning,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("stop_host_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.btn_stop_host),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            DebugConsoleCard(
                logs = debugLogs,
                onClearLogs = onClearDebugLogs
            )

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun HostHeroBanner(hostState: HostServiceState) {
    val isLive = hostState.isRunning
    val isConnected = hostState.phase == HostConnectionPhase.CONNECTED

    val infiniteTransition = rememberInfiniteTransition(label = "host_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    val badgeColor by animateColorAsState(
        targetValue = when {
            isConnected -> EmeraldActive
            isLive -> MaterialTheme.colorScheme.primary
            hostState.phase == HostConnectionPhase.ERROR -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "badge_color"
    )

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.06f),
                            MaterialTheme.colorScheme.surface
                        )
                    )
                )
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShapeCircle)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Cast,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = stringResource(R.string.host_headline),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = badgeColor.copy(alpha = 0.16f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .alpha(if (isLive) pulseAlpha else 1f)
                                    .clip(CircleShape)
                                    .background(badgeColor)
                            )
                            Text(
                                text = when {
                                    isConnected -> "LIVE"
                                    isLive -> "ACTIVE"
                                    else -> "IDLE"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = badgeColor
                            )
                        }
                    }
                }

                Text(
                    text = if (isLive || hostState.errorMessage != null) {
                        hostState.statusDetail
                    } else {
                        stringResource(R.string.host_subtitle)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                AnimatedVisibility(visible = isLive || hostState.phase == HostConnectionPhase.ERROR) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .testTag("host_pipeline_diagnostics"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PipelineStagePill(
                            label = stringResource(R.string.stage_capture),
                            active = hostState.isCapturingScreen,
                            pending = isLive && !hostState.isCapturingScreen,
                            modifier = Modifier.weight(1f)
                        )
                        PipelineStagePill(
                            label = stringResource(R.string.stage_signaling),
                            active = hostState.signalingConnected,
                            pending = isLive && !hostState.signalingConnected,
                            modifier = Modifier.weight(1f)
                        )
                        PipelineStagePill(
                            label = stringResource(R.string.stage_peer),
                            active = hostState.peerConnected,
                            pending = hostState.signalingConnected && !hostState.peerConnected,
                            modifier = Modifier.weight(1f)
                        )
                        PipelineStagePill(
                            label = stringResource(R.string.stage_control),
                            active = hostState.dataChannelOpen,
                            pending = hostState.peerConnected && !hostState.dataChannelOpen,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PipelineStagePill(
    label: String,
    active: Boolean,
    pending: Boolean,
    modifier: Modifier = Modifier
) {
    val color = when {
        active -> EmeraldActive
        pending -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = if (active || pending) 0.14f else 0.08f),
        border = BorderStroke(1.dp, color.copy(alpha = if (active) 0.45f else 0.25f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private val RoundedCornerShapeCircle = CircleShape

@Composable
private fun ShizukuTouchCard(
    status: ShizukuStatus,
    onOpenShizukuApp: () -> Unit,
    onRequestPermission: () -> Unit,
    onRebind: () -> Unit,
    onRefresh: () -> Unit,
    onRunSelfTest: (Float, Float, (Boolean, String) -> Unit) -> Unit
) {
    val accentColor = when {
        status.isReady -> EmeraldActive
        status.binderRunning -> MaterialTheme.colorScheme.primary
        else -> AmberWarning
    }
    val rootView = LocalView.current
    val scope = rememberCoroutineScope()
    var targetCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var testHits by rememberSaveable { mutableIntStateOf(0) }
    var testMessage by rememberSaveable { mutableStateOf<String?>(null) }

    val titleText = when {
        status.isReady -> stringResource(R.string.shizuku_title_ready)
        status.binderRunning && !status.permissionGranted -> stringResource(R.string.shizuku_title_need_auth)
        status.binderRunning && status.permissionGranted -> stringResource(R.string.shizuku_title_connecting)
        status.installed -> stringResource(R.string.shizuku_title_not_running)
        else -> stringResource(R.string.shizuku_title_not_installed)
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = accentColor.copy(alpha = 0.10f)
        ),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (status.isReady) Icons.Default.CheckCircle else Icons.Default.Security,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(26.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (status.isReady && status.version > 0) {
                            "$titleText (v${status.version})"
                        } else {
                            titleText
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (status.isReady) {
                            stringResource(R.string.shizuku_hint_ready)
                        } else {
                            stringResource(R.string.shizuku_hint_setup)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("refresh_shizuku_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.btn_refresh),
                        tint = accentColor
                    )
                }
            }

            if (!status.isReady) {
                val primaryLabel = when {
                    !status.installed -> stringResource(R.string.btn_install_shizuku)
                    !status.binderRunning -> stringResource(R.string.btn_open_shizuku)
                    !status.permissionGranted -> stringResource(R.string.btn_authorize_shizuku)
                    else -> stringResource(R.string.btn_bind_shizuku)
                }
                val primaryAction: () -> Unit = when {
                    !status.installed || !status.binderRunning -> onOpenShizukuApp
                    !status.permissionGranted -> onRequestPermission
                    else -> onRebind
                }
                Button(
                    onClick = primaryAction,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("shizuku_primary_action_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                if (status.lastError != null) {
                    Text(
                        text = status.lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {
                            val coords = targetCoords
                            if (coords == null || !coords.isAttached) {
                                testMessage = "Target button not positioned yet."
                                return@FilledTonalButton
                            }
                            val loc = IntArray(2)
                            rootView.getLocationOnScreen(loc)
                            val center = coords.boundsInRoot().center
                            val tx = loc[0] + center.x
                            val ty = loc[1] + center.y
                            val hitsBefore = testHits
                            testMessage = "Injecting Shizuku tap at (${tx.toInt()}, ${ty.toInt()})..."
                            onRunSelfTest(tx, ty) { ok, detail ->
                                scope.launch {
                                    delay(250L)
                                    testMessage = if (testHits > hitsBefore) {
                                        "Shizuku hardware tap verified ($detail)!"
                                    } else if (ok) {
                                        "Shizuku injected ($detail), wait or re-tap."
                                    } else {
                                        "Shizuku tap failed: $detail"
                                    }
                                }
                            }
                        },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("shizuku_self_test_button")
                    ) {
                        Icon(Icons.Default.TouchApp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_test_shizuku),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = { testHits += 1 },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(0.8f)
                            .height(48.dp)
                            .onGloballyPositioned { coords ->
                                targetCoords = coords
                            }
                            .testTag("shizuku_target_button")
                    ) {
                        Text(
                            text = "Target ($testHits)",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (testMessage != null) {
                    Text(
                        text = testMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlayPermissionCard(
    isGranted: Boolean,
    isBatteryOptimizationIgnored: Boolean,
    onOpenOverlaySettings: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    val allReady = isGranted && isBatteryOptimizationIgnored
    val accentColor = if (allReady) EmeraldActive else AmberWarning

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = accentColor.copy(alpha = 0.10f)
        ),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (allReady) Icons.Default.CheckCircle else Icons.Default.Layers,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(26.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (isGranted) {
                                R.string.overlay_title_granted
                            } else {
                                R.string.overlay_title_missing
                            }
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isGranted) {
                            stringResource(
                                R.string.overlay_realme_checklist_active,
                                if (isBatteryOptimizationIgnored) "Yes" else "No"
                            )
                        } else {
                            stringResource(R.string.overlay_hint_missing)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = stringResource(R.string.overlay_realme_checklist_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenOverlaySettings,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("grant_overlay_button")
                ) {
                    Text(
                        text = stringResource(
                            if (isGranted) {
                                R.string.btn_overlay_settings
                            } else {
                                R.string.btn_grant_overlay
                            }
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onOpenAppSettings,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("app_background_settings_button")
                ) {
                    Text(
                        text = stringResource(R.string.btn_app_background_settings),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AccessibilityStatusCard(
    isEnabled: Boolean,
    isEnabledInSettings: Boolean,
    nodeClickCompatMode: Boolean,
    onOpenSettings: () -> Unit,
    onNodeClickCompatModeChange: (Boolean) -> Unit,
    onRunSelfTest: (Float, Float, (Boolean, String) -> Unit) -> Unit,
    onRunSelfTestNodeClick: (Float, Float, (Boolean, String) -> Unit) -> Unit
) {
    val accentColor = if (isEnabled) EmeraldActive else AmberWarning
    val rootView = LocalView.current
    val scope = rememberCoroutineScope()
    var targetCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var selfTestHits by rememberSaveable { mutableIntStateOf(0) }
    var selfTestMessage by rememberSaveable { mutableStateOf<String?>(null) }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = accentColor.copy(alpha = 0.10f)
        ),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (isEnabled) {
                        Icons.Default.CheckCircle
                    } else {
                        Icons.Default.WarningAmber
                    },
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(26.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            when {
                                isEnabled -> R.string.accessibility_status_enabled
                                isEnabledInSettings -> R.string.accessibility_status_unbound
                                else -> R.string.accessibility_status_disabled
                            }
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(
                            if (!isEnabled && isEnabledInSettings) {
                                R.string.accessibility_unbound_hint
                            } else {
                                R.string.accessibility_step_hint
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            OutlinedButton(
                onClick = onOpenSettings,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("enable_accessibility_button")
            ) {
                Icon(
                    imageVector = Icons.Default.AccessibilityNew,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (isEnabled) {
                            R.string.btn_open_accessibility_settings
                        } else {
                            R.string.btn_enable_accessibility
                        }
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge
                )
            }

            if (isEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = {
                            val coords = targetCoords
                            if (coords == null || !coords.isAttached) {
                                selfTestMessage = "Target button not positioned yet."
                                return@FilledTonalButton
                            }
                            val loc = IntArray(2)
                            rootView.getLocationOnScreen(loc)
                            val center = coords.boundsInRoot().center
                            val tx = loc[0] + center.x
                            val ty = loc[1] + center.y
                            val hitsBefore = selfTestHits
                            selfTestMessage = "Testing OS touch at (${tx.toInt()}, ${ty.toInt()})..."

                            onRunSelfTest(tx, ty) { ok, detail ->
                                scope.launch {
                                    delay(250L)
                                    if (selfTestHits > hitsBefore) {
                                        selfTestMessage = "OS gesture verified ($detail)!"
                                    } else {
                                        selfTestMessage =
                                            "OS gesture ($detail) did not trigger Target; testing NodeClick fallback..."
                                        onRunSelfTestNodeClick(tx, ty) { nodeOk, nodeDetail ->
                                            scope.launch {
                                                delay(150L)
                                                if (selfTestHits > hitsBefore) {
                                                    onNodeClickCompatModeChange(true)
                                                    selfTestMessage =
                                                        "ROM blocked raw touch; Compat Tap Mode auto-enabled & verified!"
                                                } else {
                                                    selfTestMessage =
                                                        if (ok) {
                                                            "Gesture=$detail; NodeClick=$nodeOk ($nodeDetail)"
                                                        } else {
                                                            "Gesture failed ($detail); NodeClick=$nodeDetail"
                                                        }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .testTag("run_self_test_button")
                    ) {
                        Icon(Icons.Default.TouchApp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.btn_test_gesture),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = { selfTestHits += 1 },
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .onGloballyPositioned { coords ->
                                targetCoords = coords
                            }
                            .testTag("self_test_target_button")
                    ) {
                        Text(
                            text = "Target ($selfTestHits)",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = stringResource(R.string.compat_tap_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.compat_tap_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = nodeClickCompatMode,
                        onCheckedChange = onNodeClickCompatModeChange,
                        modifier = Modifier.testTag("compat_tap_switch")
                    )
                }

                if (selfTestMessage != null) {
                    Text(
                        text = selfTestMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
