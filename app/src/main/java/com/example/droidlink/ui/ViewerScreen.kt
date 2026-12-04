package com.example.droidlink.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phonelink
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.droidlink.R
import com.example.droidlink.data.GlobalAction
import com.example.droidlink.data.SignalingMode
import com.example.droidlink.data.ViewerConnectionPhase
import com.example.droidlink.data.ViewerSessionState
import com.example.droidlink.ui.theme.EmeraldActive
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    signalingMode: SignalingMode,
    wsUrl: String,
    roomId: String,
    pin: String,
    viewerState: ViewerSessionState,
    remoteVideoTrack: VideoTrack?,
    eglContext: EglBase.Context?,
    debugLogs: List<String>,
    onSignalingModeChange: (SignalingMode) -> Unit,
    onWsUrlChange: (String) -> Unit,
    onRoomIdChange: (String) -> Unit,
    onPinChange: (String) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onTap: (Float, Float, Long) -> Unit,
    onSwipe: (Float, Float, Float, Float, Long) -> Unit,
    onGlobalAction: (GlobalAction) -> Unit,
    onSendText: (String) -> Unit,
    onPingHost: () -> Unit,
    onClearDebugLogs: () -> Unit,
    onVideoDimensionsChanged: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isActiveSession = viewerState.phase != ViewerConnectionPhase.DISCONNECTED &&
        viewerState.phase != ViewerConnectionPhase.ERROR

    var configExpanded by rememberSaveable { mutableStateOf(true) }
    var pinVisible by rememberSaveable { mutableStateOf(false) }
    var remoteText by rememberSaveable { mutableStateOf("") }
    var tapIndicator by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(remoteVideoTrack) {
        if (remoteVideoTrack != null) {
            configExpanded = false
        }
    }

    LaunchedEffect(tapIndicator) {
        if (tapIndicator != null) {
            delay(280L)
            tapIndicator = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Connection header card
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val dotColor = when (viewerState.phase) {
                            ViewerConnectionPhase.CONNECTED -> EmeraldActive
                            ViewerConnectionPhase.ERROR -> MaterialTheme.colorScheme.error
                            ViewerConnectionPhase.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = viewerState.statusDetail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isActiveSession) {
                            FilledTonalButton(
                                onClick = onDisconnect,
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                modifier = Modifier
                                    .height(40.dp)
                                    .testTag("viewer_disconnect_button")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.btn_disconnect_viewer))
                            }
                        } else {
                            Button(
                                onClick = onConnect,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .height(40.dp)
                                    .testTag("viewer_connect_button")
                            ) {
                                Text(stringResource(R.string.btn_connect_viewer))
                            }
                        }

                        IconButton(
                            onClick = { configExpanded = !configExpanded },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = if (configExpanded) {
                                    Icons.Default.ExpandLess
                                } else {
                                    Icons.Default.ExpandMore
                                },
                                contentDescription = if (configExpanded) "Collapse settings" else "Expand settings"
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = configExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SegmentedButton(
                                selected = signalingMode == SignalingMode.FIREBASE_CLOUD,
                                onClick = { onSignalingModeChange(SignalingMode.FIREBASE_CLOUD) },
                                enabled = !isActiveSession,
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                modifier = Modifier.testTag("viewer_mode_firebase")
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
                                enabled = !isActiveSession,
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                modifier = Modifier.testTag("viewer_mode_custom_ws")
                            ) {
                                Text(
                                    text = stringResource(R.string.mode_custom_ws),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        AnimatedVisibility(visible = signalingMode == SignalingMode.CUSTOM_WS) {
                            OutlinedTextField(
                                value = wsUrl,
                                onValueChange = onWsUrlChange,
                                enabled = !isActiveSession,
                                label = { Text(stringResource(R.string.label_ws_url)) },
                                leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("viewer_ws_url_input")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = roomId,
                                onValueChange = onRoomIdChange,
                                enabled = !isActiveSession,
                                label = { Text(stringResource(R.string.label_room_id)) },
                                leadingIcon = { Icon(Icons.Default.Tag, contentDescription = null) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("viewer_room_id_input")
                            )

                            OutlinedTextField(
                                value = pin,
                                onValueChange = onPinChange,
                                enabled = !isActiveSession,
                                label = { Text(stringResource(R.string.label_room_pin)) },
                                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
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
                                    .testTag("viewer_pin_input")
                            )
                        }
                    }
                }
            }
        }

        // Remote screen viewport
        Surface(
            shape = MaterialTheme.shapes.large,
            color = Color.Black,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("remote_screen_viewport")
        ) {
            if (remoteVideoTrack != null && eglContext != null) {
                Box(modifier = Modifier.fillMaxSize()) {
                    RemoteVideoSurface(
                        videoTrack = remoteVideoTrack,
                        eglContext = eglContext,
                        onDimensionsChanged = onVideoDimensionsChanged,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Transparent touch capture overlay with letterbox-aware normalized coordinates
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(
                                viewerState.dataChannelOpen,
                                viewerState.remoteVideoWidth,
                                viewerState.remoteVideoHeight
                            ) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val startTime = SystemClock.uptimeMillis()
                                    val startPos = down.position
                                    var lastPos = startPos

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: break
                                        lastPos = change.position
                                        change.consume()
                                        if (!change.pressed) break
                                    }

                                    val boxW = size.width.toFloat().coerceAtLeast(1f)
                                    val boxH = size.height.toFloat().coerceAtLeast(1f)
                                    val vidW = viewerState.remoteVideoWidth.toFloat()
                                    val vidH = viewerState.remoteVideoHeight.toFloat()

                                    var drawLeft = 0f
                                    var drawTop = 0f
                                    var drawW = boxW
                                    var drawH = boxH

                                    if (vidW > 0f && vidH > 0f) {
                                        val videoAspect = vidW / vidH
                                        val boxAspect = boxW / boxH
                                        if (boxAspect > videoAspect) {
                                            drawW = boxH * videoAspect
                                            drawLeft = (boxW - drawW) / 2f
                                        } else {
                                            drawH = boxW / videoAspect
                                            drawTop = (boxH - drawH) / 2f
                                        }
                                    }

                                    val x1 = ((startPos.x - drawLeft) / drawW.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val y1 = ((startPos.y - drawTop) / drawH.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val x2 = ((lastPos.x - drawLeft) / drawW.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    val y2 = ((lastPos.y - drawTop) / drawH.coerceAtLeast(1f)).coerceIn(0f, 1f)

                                    val pressDuration = (SystemClock.uptimeMillis() - startTime)
                                    val dx = abs(x2 - x1)
                                    val dy = abs(y2 - y1)
                                    if (dx < 0.015f && dy < 0.015f) {
                                        if (viewerState.dataChannelOpen) {
                                            tapIndicator = lastPos
                                        }
                                        val tapDur = if (pressDuration >= 350L) {
                                            pressDuration.coerceIn(350L, 1500L)
                                        } else {
                                            80L
                                        }
                                        onTap(x2, y2, tapDur)
                                    } else {
                                        val duration = pressDuration.coerceIn(120L, 1000L)
                                        onSwipe(x1, y1, x2, y2, duration)
                                    }
                                }
                            }
                    )

                    val indicator = tapIndicator
                    if (indicator != null) {
                        val ringColor = MaterialTheme.colorScheme.primary
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawCircle(
                                color = ringColor.copy(alpha = 0.45f),
                                radius = 28.dp.toPx(),
                                center = indicator
                            )
                            drawCircle(
                                color = ringColor,
                                radius = 8.dp.toPx(),
                                center = indicator
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.Phonelink,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.viewer_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = viewerState.errorMessage ?: stringResource(R.string.viewer_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (viewerState.errorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            Color(0xFF94A3B8)
                        },
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        // Control Deck: Back / Home / Recents / Notifications + Text Input
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RemoteNavButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        label = stringResource(R.string.action_back),
                        enabled = viewerState.dataChannelOpen,
                        onClick = { onGlobalAction(GlobalAction.BACK) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remote_back_button")
                    )
                    RemoteNavButton(
                        icon = Icons.Default.Home,
                        label = stringResource(R.string.action_home),
                        enabled = viewerState.dataChannelOpen,
                        onClick = { onGlobalAction(GlobalAction.HOME) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remote_home_button")
                    )
                    RemoteNavButton(
                        icon = Icons.Default.Apps,
                        label = stringResource(R.string.action_recents),
                        enabled = viewerState.dataChannelOpen,
                        onClick = { onGlobalAction(GlobalAction.RECENTS) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remote_recents_button")
                    )
                    RemoteNavButton(
                        icon = Icons.Default.Notifications,
                        label = stringResource(R.string.action_notifications),
                        enabled = viewerState.dataChannelOpen,
                        onClick = { onGlobalAction(GlobalAction.NOTIFICATIONS) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remote_notifications_button")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = remoteText,
                        onValueChange = { remoteText = it },
                        enabled = viewerState.dataChannelOpen,
                        placeholder = { Text(stringResource(R.string.hint_remote_text)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (remoteText.isNotBlank()) {
                                    onSendText(remoteText)
                                    remoteText = ""
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("remote_text_input")
                    )

                    FilledIconButton(
                        onClick = {
                            if (remoteText.isNotBlank()) {
                                onSendText(remoteText)
                                remoteText = ""
                            }
                        },
                        enabled = viewerState.dataChannelOpen && remoteText.isNotBlank(),
                        modifier = Modifier
                            .size(52.dp)
                            .testTag("remote_send_text_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.btn_send_text)
                        )
                    }

                    FilledTonalButton(
                        onClick = onPingHost,
                        enabled = viewerState.dataChannelOpen,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("viewer_ping_host_button")
                    ) {
                        Text(stringResource(R.string.btn_ping_host))
                    }
                }
            }
        }

        DebugConsoleCard(
            logs = debugLogs,
            onClearLogs = onClearDebugLogs
        )
    }
}

@Composable
private fun RemoteNavButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        modifier = modifier.height(48.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RemoteVideoSurface(
    videoTrack: VideoTrack,
    eglContext: EglBase.Context,
    onDimensionsChanged: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var rendererRef by remember { mutableStateOf<SurfaceViewRenderer?>(null) }

    DisposableEffect(videoTrack, rendererRef) {
        val renderer = rendererRef
        if (renderer != null) {
            try {
                videoTrack.addSink(renderer)
            } catch (_: Exception) {
            }
        }
        onDispose {
            if (renderer != null) {
                try {
                    videoTrack.removeSink(renderer)
                } catch (_: Exception) {
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                rendererRef?.release()
            } catch (_: Exception) {
            }
            rendererRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                init(
                    eglContext,
                    object : RendererCommon.RendererEvents {
                        override fun onFirstFrameRendered() {}
                        override fun onFrameResolutionChanged(
                            videoWidth: Int,
                            videoHeight: Int,
                            rotation: Int
                        ) {
                            val rotatedW = if (rotation == 90 || rotation == 270) videoHeight else videoWidth
                            val rotatedH = if (rotation == 90 || rotation == 270) videoWidth else videoHeight
                            post { onDimensionsChanged(rotatedW, rotatedH) }
                        }
                    }
                )
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                rendererRef = this
            }
        }
    )
}
