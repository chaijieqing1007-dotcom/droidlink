package com.example.droidlink.ui

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Phonelink
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Phonelink
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.droidlink.R
import com.example.droidlink.auth.authStateFlow
import com.example.droidlink.auth.signOut
import com.example.droidlink.data.DroidLinkRepository
import com.example.droidlink.data.HostConnectionPhase
import com.example.droidlink.service.ScreenShareService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.serialization.Serializable

@Serializable
data object HostRoute

@Serializable
data object ViewerRoute

@Composable
fun DroidLinkApp(
    widthSizeClass: WindowWidthSizeClass
) {
    val authUser by remember { Firebase.auth.authStateFlow() }
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    val user = authUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedDroidLinkApp(
                uid = user.uid,
                userEmail = user.email,
                widthSizeClass = widthSizeClass
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedDroidLinkApp(
    uid: String,
    userEmail: String?,
    widthSizeClass: WindowWidthSizeClass
) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val firestore = remember(application) {
        FirebaseFirestore.getInstance(application.getString(R.string.firestore_database_id))
    }
    val viewModel: DroidLinkViewModel = viewModel(
        key = uid,
        factory = viewModelFactory {
            initializer {
                DroidLinkViewModel(application, firestore)
            }
        }
    )

    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val signalingMode by viewModel.signalingMode.collectAsStateWithLifecycle()
    val wsUrl by viewModel.wsUrl.collectAsStateWithLifecycle()
    val roomId by viewModel.roomId.collectAsStateWithLifecycle()
    val pin by viewModel.pin.collectAsStateWithLifecycle()
    val isAccessibilityEnabled by viewModel.isAccessibilityEnabled.collectAsStateWithLifecycle()
    val isAccessibilityEnabledInSettings by viewModel.isAccessibilityEnabledInSettings.collectAsStateWithLifecycle()
    val isOverlayPermissionGranted by viewModel.isOverlayPermissionGranted.collectAsStateWithLifecycle()
    val isBatteryOptimizationIgnored by viewModel.isBatteryOptimizationIgnored.collectAsStateWithLifecycle()
    val shizukuStatus by viewModel.shizukuStatus.collectAsStateWithLifecycle()
    val hostState by viewModel.hostState.collectAsStateWithLifecycle()
    val viewerState by viewModel.viewerState.collectAsStateWithLifecycle()
    val remoteVideoTrack by viewModel.remoteVideoTrack.collectAsStateWithLifecycle()
    val debugLogs by viewModel.debugLogs.collectAsStateWithLifecycle()
    val nodeClickCompatMode by viewModel.nodeClickCompatMode.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshAccessibilityStatus(context)
        viewModel.refreshOverlayPermission(context)
        viewModel.refreshShizukuStatus()
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val overlayPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshOverlayPermission(context)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshAccessibilityStatus(context)
        viewModel.refreshOverlayPermission(context)
        viewModel.refreshShizukuStatus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(context, ScreenShareService::class.java).apply {
                action = ScreenShareService.ACTION_START
                putExtra(ScreenShareService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenShareService.EXTRA_DATA, result.data)
                putExtra(ScreenShareService.EXTRA_SIGNALING_MODE, signalingMode.name)
                putExtra(ScreenShareService.EXTRA_WS_URL, wsUrl.trim())
                putExtra(ScreenShareService.EXTRA_ROOM_ID, roomId.trim())
                putExtra(ScreenShareService.EXTRA_PIN, pin.trim())
            }
            ContextCompat.startForegroundService(context, serviceIntent)
        } else {
            DroidLinkRepository.updateHostState {
                it.copy(
                    isRunning = false,
                    phase = HostConnectionPhase.ERROR,
                    isCapturingScreen = false,
                    signalingConnected = false,
                    peerConnected = false,
                    dataChannelOpen = false,
                    statusDetail = context.getString(R.string.status_capture_cancelled),
                    errorMessage = context.getString(R.string.error_capture_cancelled)
                )
            }
        }
    }

    val useNavRail = widthSizeClass != WindowWidthSizeClass.Compact
    val isHostSelected = currentDestination?.hasRoute<HostRoute>() != false
    val isViewerSelected = currentDestination?.hasRoute<ViewerRoute>() == true

    fun navigateTo(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            signOut(
                                credentialManager = credentialManager,
                                scope = scope,
                                onBeforeSignOut = {
                                    context.stopService(Intent(context, ScreenShareService::class.java))
                                    viewModel.disconnectViewer()
                                }
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("sign_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = userEmail?.let { "${stringResource(R.string.btn_sign_out)} ($it)" }
                                ?: stringResource(R.string.btn_sign_out)
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        },
        bottomBar = {
            if (!useNavRail) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    NavigationBarItem(
                        selected = isHostSelected,
                        onClick = { navigateTo(HostRoute) },
                        icon = {
                            Icon(
                                imageVector = if (isHostSelected) Icons.Filled.Cast else Icons.Outlined.Cast,
                                contentDescription = stringResource(R.string.nav_host)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_host)) },
                        modifier = Modifier.testTag("nav_host_tab")
                    )
                    NavigationBarItem(
                        selected = isViewerSelected,
                        onClick = { navigateTo(ViewerRoute) },
                        icon = {
                            Icon(
                                imageVector = if (isViewerSelected) Icons.Filled.Phonelink else Icons.Outlined.Phonelink,
                                contentDescription = stringResource(R.string.nav_viewer)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_viewer)) },
                        modifier = Modifier.testTag("nav_viewer_tab")
                    )
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (useNavRail) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    NavigationRailItem(
                        selected = isHostSelected,
                        onClick = { navigateTo(HostRoute) },
                        icon = {
                            Icon(
                                imageVector = if (isHostSelected) Icons.Filled.Cast else Icons.Outlined.Cast,
                                contentDescription = stringResource(R.string.nav_host)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_host)) },
                        modifier = Modifier.testTag("nav_host_rail")
                    )
                    NavigationRailItem(
                        selected = isViewerSelected,
                        onClick = { navigateTo(ViewerRoute) },
                        icon = {
                            Icon(
                                imageVector = if (isViewerSelected) Icons.Filled.Phonelink else Icons.Outlined.Phonelink,
                                contentDescription = stringResource(R.string.nav_viewer)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_viewer)) },
                        modifier = Modifier.testTag("nav_viewer_rail")
                    )
                }
            }

            NavHost(
                navController = navController,
                startDestination = HostRoute,
                modifier = Modifier.weight(1f)
            ) {
                composable<HostRoute> {
                    HostScreen(
                        signalingMode = signalingMode,
                        wsUrl = wsUrl,
                        roomId = roomId,
                        pin = pin,
                        isAccessibilityEnabled = isAccessibilityEnabled,
                        isAccessibilityEnabledInSettings = isAccessibilityEnabledInSettings,
                        isOverlayPermissionGranted = isOverlayPermissionGranted,
                        isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                        shizukuStatus = shizukuStatus,
                        nodeClickCompatMode = nodeClickCompatMode,
                        hostState = hostState,
                        debugLogs = debugLogs,
                        onSignalingModeChange = viewModel::updateSignalingMode,
                        onWsUrlChange = viewModel::updateWsUrl,
                        onRoomIdChange = viewModel::updateRoomId,
                        onPinChange = viewModel::updatePin,
                        onOpenAccessibilitySettings = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenOverlaySettings = {
                            val packageIntent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            runCatching {
                                overlayPermLauncher.launch(packageIntent)
                            }.onFailure {
                                overlayPermLauncher.launch(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                )
                            }
                        },
                        onOpenAppSettings = {
                            val appInfoIntent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                            runCatching { context.startActivity(appInfoIntent) }
                        },
                        onNodeClickCompatModeChange = viewModel::setNodeClickCompatMode,
                        onRunAccessibilitySelfTest = viewModel::runAccessibilitySelfTest,
                        onRunAccessibilitySelfTestNodeClick = viewModel::runAccessibilitySelfTestNodeClick,
                        onOpenShizukuApp = { viewModel.openShizukuApp(context) },
                        onRequestShizukuPermission = viewModel::requestShizukuPermission,
                        onRebindShizuku = viewModel::rebindShizuku,
                        onRefreshShizuku = viewModel::refreshShizukuStatus,
                        onRunShizukuSelfTest = viewModel::runShizukuSelfTest,
                        onClearDebugLogs = viewModel::clearDebugLogs,
                        onStartHost = {
                            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                                as MediaProjectionManager
                            projectionLauncher.launch(mgr.createScreenCaptureIntent())
                        },
                        onStopHost = {
                            context.stopService(Intent(context, ScreenShareService::class.java))
                        }
                    )
                }

                composable<ViewerRoute> {
                    ViewerScreen(
                        signalingMode = signalingMode,
                        wsUrl = wsUrl,
                        roomId = roomId,
                        pin = pin,
                        viewerState = viewerState,
                        remoteVideoTrack = remoteVideoTrack,
                        eglContext = viewModel.viewerEglContext,
                        debugLogs = debugLogs,
                        onSignalingModeChange = viewModel::updateSignalingMode,
                        onWsUrlChange = viewModel::updateWsUrl,
                        onRoomIdChange = viewModel::updateRoomId,
                        onPinChange = viewModel::updatePin,
                        onConnect = viewModel::connectViewer,
                        onDisconnect = viewModel::disconnectViewer,
                        onTap = viewModel::sendTap,
                        onSwipe = viewModel::sendSwipe,
                        onGlobalAction = viewModel::sendGlobalAction,
                        onSendText = viewModel::sendRemoteText,
                        onPingHost = viewModel::sendPing,
                        onClearDebugLogs = viewModel::clearDebugLogs,
                        onVideoDimensionsChanged = viewModel::updateRemoteVideoDimensions
                    )
                }
            }
        }
    }
}
