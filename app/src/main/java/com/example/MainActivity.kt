package com.example

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.local.BridgePreferencesStore
import com.example.data.local.DownloadStatus
import com.example.data.local.GhostEraserDatabase
import com.example.data.remote.GhostEraserBridgeClient
import com.example.data.repository.StudioRepository
import com.example.media.IdmDownloadEngine
import com.example.media.VideoMediaManager
import com.example.ui.components.GlassNavDestination
import com.example.ui.components.LiquidGlassFloatingNavBar
import com.example.ui.components.ObsidianMaroonBackdrop
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.IdmGrabberScreen
import com.example.ui.screens.IdmQueueScreen
import com.example.ui.screens.StudioHubScreen
import com.example.ui.theme.GhostEraserTheme
import com.example.ui.viewmodel.EditorViewModel
import com.example.ui.viewmodel.HubViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {

    private val pendingDeepLinkFlow = MutableStateFlow<Uri?>(null)

    private val repository: StudioRepository by lazy {
        val appCtx = applicationContext
        val dao = GhostEraserDatabase.getInstance(appCtx).ghostEraserDao()
        val mediaManager = VideoMediaManager(appCtx)
        val prefsStore = BridgePreferencesStore(appCtx)
        val idmEngine = IdmDownloadEngine(dao, mediaManager) {
            val ep = prefsStore.getActiveEndpoint()
            ep.baseUrl to ep.apiKey
        }
        StudioRepository(
            appContext = appCtx,
            dao = dao,
            prefsStore = prefsStore,
            mediaManager = mediaManager,
            backendClient = GhostEraserBridgeClient(),
            idmEngine = idmEngine
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            GhostEraserTheme {
                GhostEraserApp(
                    repository = repository,
                    deepLinkFlow = pendingDeepLinkFlow.asStateFlow(),
                    onDeepLinkConsumed = { pendingDeepLinkFlow.value = null }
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
        val data = intent?.data ?: return
        if (data.scheme == "ghosteraser" && data.host == "connect") {
            pendingDeepLinkFlow.value = data
        }
    }
}

private const val ROUTE_SHELL = "studio_shell"
private const val ROUTE_EDITOR = "editor/{projectId}?preset={preset}"

private const val TAB_STUDIO = "studio"
private const val TAB_GRAB = "grab"
private const val TAB_QUEUE = "queue"

@Composable
private fun GhostEraserApp(
    repository: StudioRepository,
    deepLinkFlow: StateFlow<Uri?>,
    onDeepLinkConsumed: () -> Unit
) {
    val navController = rememberNavController()
    val hubFactory = remember(repository) { HubViewModel.Factory(repository) }
    val hubViewModel: HubViewModel = viewModel(factory = hubFactory)
    val deepLink by deepLinkFlow.collectAsStateWithLifecycle()

    LaunchedEffect(deepLink) {
        deepLink?.let { uri ->
            hubViewModel.handleColabDeepLink(uri)
            onDeepLinkConsumed()
        }
    }

    NavHost(
        navController = navController,
        startDestination = ROUTE_SHELL
    ) {
        composable(ROUTE_SHELL) {
            LiquidStudioShell(
                hubViewModel = hubViewModel,
                onOpenEditor = { projectId, preset ->
                    navController.navigate("editor/$projectId?preset=$preset")
                }
            )
        }
        composable(
            route = ROUTE_EDITOR,
            arguments = listOf(
                navArgument("projectId") { type = NavType.LongType },
                navArgument("preset") {
                    type = NavType.StringType
                    defaultValue = "none"
                }
            )
        ) { backStackEntry ->
            val projectId = backStackEntry.arguments?.getLong("projectId") ?: return@composable
            val preset = backStackEntry.arguments?.getString("preset") ?: "none"
            val editorFactory = remember(projectId, preset, repository) {
                EditorViewModel.Factory(projectId, repository, initialPreset = preset)
            }
            val editorViewModel: EditorViewModel = viewModel(
                key = "editor_${projectId}_$preset",
                factory = editorFactory
            )
            EditorScreen(
                editorViewModel = editorViewModel,
                hubViewModel = hubViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}

@Composable
private fun LiquidStudioShell(
    hubViewModel: HubViewModel,
    onOpenEditor: (Long, String) -> Unit
) {
    var activeTab by rememberSaveable { mutableStateOf(TAB_STUDIO) }
    BackHandler(enabled = activeTab != TAB_STUDIO) {
        activeTab = TAB_STUDIO
    }
    val downloads by hubViewModel.downloads.collectAsStateWithLifecycle()
    val uiState by hubViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val activeDownloadCount = downloads.count {
        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
    }

    LaunchedEffect(uiState.bannerMessage) {
        uiState.bannerMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            hubViewModel.clearBanner()
        }
    }

    val destinations = listOf(
        GlassNavDestination(
            route = TAB_STUDIO,
            label = stringResource(R.string.nav_studio),
            icon = Icons.Rounded.AutoAwesomeMosaic
        ),
        GlassNavDestination(
            route = TAB_GRAB,
            label = stringResource(R.string.nav_grab),
            icon = Icons.Rounded.CloudDownload
        ),
        GlassNavDestination(
            route = TAB_QUEUE,
            label = stringResource(R.string.nav_queue),
            icon = Icons.Rounded.DownloadForOffline,
            badgeCount = activeDownloadCount
        )
    )

    ObsidianMaroonBackdrop {
        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(160))
                },
                label = "studioTabTransition",
                modifier = Modifier.fillMaxSize()
            ) { tab ->
                when (tab) {
                    TAB_STUDIO -> StudioHubScreen(
                        viewModel = hubViewModel,
                        onOpenEditor = onOpenEditor,
                        onOpenIdmGrabber = { activeTab = TAB_GRAB }
                    )
                    TAB_GRAB -> IdmGrabberScreen(
                        viewModel = hubViewModel,
                        onNavigateToQueue = { activeTab = TAB_QUEUE }
                    )
                    else -> IdmQueueScreen(
                        viewModel = hubViewModel,
                        onOpenEditor = { id -> onOpenEditor(id, "none") },
                        onGoToGrabber = { activeTab = TAB_GRAB }
                    )
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 92.dp, start = 16.dp, end = 16.dp)
            )

            LiquidGlassFloatingNavBar(
                destinations = destinations,
                currentRoute = activeTab,
                onSelect = { activeTab = it },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}
