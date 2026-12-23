package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.service.ScreenCaptureService
import com.example.ui.editor.EditorScreen
import com.example.ui.gallery.GalleryScreen
import com.example.ui.home.CaptureHubScreen
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.theme.ScrollSnapTheme
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.UiEvent
import com.example.util.PermissionHelper

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HUB = "hub"
    const val GALLERY = "gallery"
    const val PERMISSIONS = "permissions"
    const val EDITOR = "editor/{captureId}"

    fun editor(id: Long) = "editor/$id"
}

private data class TopTab(
    val route: String,
    val labelRes: Int,
    val iconSelected: ImageVector,
    val iconUnselected: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val pendingOpenCaptureId = mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            ScrollSnapTheme(darkTheme = true) {
                ScrollSnapRoot(
                    viewModel = viewModel,
                    pendingOpenCaptureId = pendingOpenCaptureId.value,
                    onConsumePendingCapture = { pendingOpenCaptureId.value = null },
                    onMinimizeApp = { moveTaskToBack(true) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val captureId = intent?.getLongExtra(EXTRA_OPEN_CAPTURE_ID, -1L) ?: -1L
        if (captureId > 0L) {
            pendingOpenCaptureId.value = captureId
            intent?.removeExtra(EXTRA_OPEN_CAPTURE_ID)
        }
    }

    companion object {
        const val EXTRA_OPEN_CAPTURE_ID = "extra_open_capture_id"
    }
}

@Composable
private fun ScrollSnapRoot(
    viewModel: MainViewModel,
    pendingOpenCaptureId: Long?,
    onConsumePendingCapture: () -> Unit,
    onMinimizeApp: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
    val allCaptures by viewModel.allCaptures.collectAsStateWithLifecycle()
    val filteredCaptures by viewModel.filteredCaptures.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val ocrRunningId by viewModel.ocrRunningId.collectAsStateWithLifecycle()
    val ocrProgress by viewModel.ocrProgress.collectAsStateWithLifecycle()
    val isCroppingBusy by viewModel.isCroppingBusy.collectAsStateWithLifecycle()

    // Track whether onboarding screen should be shown on initial launch
    var onboardingDismissed by remember { mutableStateOf(false) }

    // Refresh Overlay / Accessibility / Notification status every time user returns from Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // One-shot UI events (Snackbars, Share intents)
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is UiEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.ShareImage -> {
                    val item = allCaptures.firstOrNull { it.id == event.captureId }
                    if (item != null) {
                        val uri = viewModel.getShareUri(item)
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = if (item.filePath.endsWith(".jpg", true)) "image/jpeg" else "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share long screenshot"))
                    }
                }
                is UiEvent.ShareText -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, event.title)
                        putExtra(Intent.EXTRA_TEXT, event.text)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share extracted text"))
                }
            }
        }
    }

    // Handle post-capture navigation directly into the Editor
    LaunchedEffect(pendingOpenCaptureId) {
        if (pendingOpenCaptureId != null && pendingOpenCaptureId > 0L) {
            navController.navigate(Routes.editor(pendingOpenCaptureId)) {
                launchSingleTop = true
            }
            viewModel.acknowledgeSessionResult()
            onConsumePendingCapture()
        }
    }

    // Runtime notification permission launcher (Android 13+)
    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    // MediaProjection launcher
    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = ScreenCaptureService.startCaptureIntent(
                context = context,
                resultCode = result.resultCode,
                data = data
            )
            ContextCompat.startForegroundService(context, serviceIntent)
            onMinimizeApp()
        }
    }

    fun launchCaptureFlow() {
        viewModel.refreshPermissions()
        if (!PermissionHelper.hasOverlay(context)) {
            context.startActivity(PermissionHelper.buildOverlaySettingsIntent(context))
            return
        }
        val projectionManager = context.getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!PermissionHelper.hasNotificationPermission(context)) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.startActivity(PermissionHelper.buildNotificationSettingsIntent(context))
            }
        }
    }

    val showOnboarding = !settings.onboardingCompleted && !onboardingDismissed

    if (showOnboarding) {
        OnboardingScreen(
            permissions = permissions,
            onRequestOverlay = {
                context.startActivity(PermissionHelper.buildOverlaySettingsIntent(context))
            },
            onRequestAccessibility = {
                context.startActivity(PermissionHelper.buildAccessibilitySettingsIntent())
            },
            onRequestNotifications = { requestNotifications() },
            onRequestScreenCaptureDemo = {
                val projectionManager = context.getSystemService(MediaProjectionManager::class.java)
                projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
            },
            onContinue = {
                onboardingDismissed = true
                viewModel.completeOnboarding()
            },
            onSkip = {
                onboardingDismissed = true
                viewModel.completeOnboarding()
            }
        )
        return
    }

    val tabs = remember {
        listOf(
            TopTab(
                route = Routes.HUB,
                labelRes = R.string.nav_capture,
                iconSelected = Icons.Rounded.RadioButtonChecked,
                iconUnselected = Icons.Outlined.RadioButtonChecked,
                testTag = "nav_tab_capture"
            ),
            TopTab(
                route = Routes.GALLERY,
                labelRes = R.string.nav_gallery,
                iconSelected = Icons.Rounded.PhotoLibrary,
                iconUnselected = Icons.Outlined.PhotoLibrary,
                testTag = "nav_tab_gallery"
            ),
            TopTab(
                route = Routes.PERMISSIONS,
                labelRes = R.string.nav_setup,
                iconSelected = Icons.Rounded.Security,
                iconUnselected = Icons.Outlined.Security,
                testTag = "nav_tab_setup"
            )
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val isTopLevel = currentRoute in listOf(Routes.HUB, Routes.GALLERY, Routes.PERMISSIONS)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (isTopLevel && !useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 0.dp
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HUB) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.iconSelected else tab.iconUnselected,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isTopLevel && useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(modifier = Modifier.weight(1f))
                        tabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HUB) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.iconSelected else tab.iconUnselected,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }

                NavHost(
                    navController = navController,
                    startDestination = Routes.HUB,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(Routes.HUB) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background
                        ) { safePad ->
                            CaptureHubScreen(
                                settings = settings,
                                permissions = permissions,
                                sessionState = sessionState,
                                recentCaptures = allCaptures,
                                onStartCapture = { launchCaptureFlow() },
                                onOpenPermissions = {
                                    navController.navigate(Routes.PERMISSIONS) {
                                        popUpTo(Routes.HUB) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                onOpenGallery = {
                                    navController.navigate(Routes.GALLERY) {
                                        popUpTo(Routes.HUB) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                onOpenCapture = { id ->
                                    navController.navigate(Routes.editor(id))
                                },
                                onIntervalChange = viewModel::updateScrollInterval,
                                onDistanceChange = viewModel::updateScrollDistance,
                                onHeaderCropChange = viewModel::updateHeaderCrop,
                                onFooterCropChange = viewModel::updateFooterCrop,
                                onMaxFramesChange = viewModel::updateMaxFrames,
                                onAutoOcrToggle = viewModel::updateAutoOcr,
                                modifier = Modifier.padding(top = safePad.calculateTopPadding())
                            )
                        }
                    }

                    composable(Routes.GALLERY) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background
                        ) { safePad ->
                            GalleryScreen(
                                captures = filteredCaptures,
                                totalCount = allCaptures.size,
                                searchQuery = searchQuery,
                                onSearchQueryChange = viewModel::updateSearchQuery,
                                onOpenCapture = { id ->
                                    navController.navigate(Routes.editor(id))
                                },
                                modifier = Modifier.padding(top = safePad.calculateTopPadding())
                            )
                        }
                    }

                    composable(Routes.PERMISSIONS) {
                        Scaffold(
                            containerColor = MaterialTheme.colorScheme.background
                        ) { safePad ->
                            OnboardingScreen(
                                permissions = permissions,
                                onRequestOverlay = {
                                    context.startActivity(PermissionHelper.buildOverlaySettingsIntent(context))
                                },
                                onRequestAccessibility = {
                                    context.startActivity(PermissionHelper.buildAccessibilitySettingsIntent())
                                },
                                onRequestNotifications = { requestNotifications() },
                                onRequestScreenCaptureDemo = { launchCaptureFlow() },
                                onContinue = {},
                                onSkip = {},
                                isStandaloneSetupTab = true,
                                modifier = Modifier.padding(top = safePad.calculateTopPadding())
                            )
                        }
                    }

                    composable(
                        route = Routes.EDITOR,
                        arguments = listOf(navArgument("captureId") { type = NavType.LongType })
                    ) { backStackEntry ->
                        val captureId = backStackEntry.arguments?.getLong("captureId") ?: -1L
                        val capture by viewModel.observeCapture(captureId)
                            .collectAsStateWithLifecycle(initialValue = null)

                        EditorScreen(
                            capture = capture,
                            isOcrRunning = ocrRunningId == captureId,
                            ocrProgress = ocrProgress,
                            isCroppingBusy = isCroppingBusy,
                            onBack = { navController.popBackStack() },
                            onRename = { viewModel.renameCapture(captureId, it) },
                            onApplyCrop = { top, bottom -> viewModel.applyCrop(captureId, top, bottom) },
                            onSaveToGallery = { viewModel.saveToGallery(captureId) },
                            onShareImage = { viewModel.requestShareImage(captureId) },
                            onShareText = { text ->
                                viewModel.requestShareText(capture?.title ?: "OCR Text", text)
                            },
                            onRunOcr = { viewModel.runOcr(captureId) },
                            onDelete = {
                                viewModel.deleteCapture(captureId) {
                                    navController.popBackStack()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
