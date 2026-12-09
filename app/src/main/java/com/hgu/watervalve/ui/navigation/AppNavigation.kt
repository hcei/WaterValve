package com.hgu.watervalve.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.ui.NavDisplay
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.ui.SessionStatus
import com.hgu.watervalve.ui.StartupViewModel
import com.hgu.watervalve.ui.home.HomeScreen
import com.hgu.watervalve.ui.valve.ValveScreen
import com.hgu.watervalve.worker.TokenRefreshWorker
import kotlinx.serialization.Serializable

/**
 * Navigation3 路由定义。
 */
@Serializable
object HomeRoute : NavKey, java.io.Serializable

@Serializable
data class ValveRoute(val deviceId: String, val qrContent: String = "") : NavKey, java.io.Serializable

/**
 * App 导航图（单主壳层架构）：
 * - 常驻 [HomeRoute]（`MainShellScreen`）作为根画面；
 * - 未登录 / 退登时不再切全屏 `LoginRoute` 或 `finishAffinity()` 杀进程，而是由 `MainShellScreen`
 *   高斯模糊底层设备列表并弹出悬浮 Glisse 登录 Modal（支持关闭进入只读预览态）；
 * - 补齐 Navigation3 `rememberSaveableStateHolderNavEntryDecorator` + `rememberViewModelStoreNavEntryDecorator`，
 *   确保子路由出栈即销毁 `ViewModelStore`；
 * - 统一缓冲并消费来自 `StartupViewModel.deepLinkEvents` 的 Widget Deep-Link（未登录/续签期暂存，认证成功后立即跳转）。
 */
@Composable
fun AppNavigation(
    modifier: Modifier = Modifier,
    startupViewModel: StartupViewModel = hiltViewModel(),
    sessionManager: SessionManager? = null,
) {
    val navBackStack = rememberNavBackStack(HomeRoute)
    val sessionStatus by startupViewModel.sessionStatus.collectAsState()
    val pendingDeepLink by startupViewModel.pendingDeepLink.collectAsState()
    val isLoginModalOpen by startupViewModel.isLoginModalOpen.collectAsState()
    val isPreviewModalOpen by startupViewModel.isPreviewModalOpen.collectAsState()
    val loginResetTick by startupViewModel.loginResetTick.collectAsState()
    val appContext = LocalContext.current.applicationContext

    val hasSeenOnboarding by (sessionManager?.hasSeenOnboarding?.collectAsState(initial = true)
        ?: remember { mutableStateOf(true) })
    val showHelpInitially = !hasSeenOnboarding

    // 收集已登录态直接推入的 Widget Deep-Link
    LaunchedEffect(startupViewModel) {
        startupViewModel.deepLinkEvents.collect { target ->
            val id = target.deviceId?.takeIf { it.isNotBlank() } ?: return@collect
            if (startupViewModel.sessionStatus.value is SessionStatus.Authenticated) {
                val route = ValveRoute(id, target.qrContent)
                if (navBackStack.lastOrNull() != route) {
                    navBackStack.add(route)
                }
            }
        }
    }

    // 认证/静默续签完成后恢复 12h Token 刷新调度并消费暂存 Deep-Link
    LaunchedEffect(sessionStatus, pendingDeepLink) {
        if (sessionStatus is SessionStatus.Authenticated) {
            TokenRefreshWorker.enqueuePeriodic(appContext)
            val target = startupViewModel.consumePendingDeepLink()
            val id = target?.deviceId?.takeIf { it.isNotBlank() }
            if (id != null) {
                val route = ValveRoute(id, target.qrContent)
                if (navBackStack.lastOrNull() != route) {
                    navBackStack.add(route)
                }
            }
        }
    }

    val entryProvider: (NavKey) -> NavEntry<NavKey> = { key ->
        @Suppress("UNCHECKED_CAST")
        when (key) {
            is HomeRoute -> NavEntry(
                key = key,
                contentKey = key,
                metadata = emptyMap(),
            ) { _ ->
                HomeScreen(
                    onLogout = {
                        // 原子清理已完成，不杀进程：清掉子路由并弹出悬浮登录 Modal
                        while (navBackStack.size > 1) {
                            navBackStack.removeLastOrNull()
                        }
                        startupViewModel.onLoggedOut()
                    },
                    sessionStatus = sessionStatus,
                    isLoginModalOpen = isLoginModalOpen,
                    isPreviewModalOpen = isPreviewModalOpen,
                    loginResetTick = loginResetTick,
                    onOpenLoginModal = { startupViewModel.openLoginModal() },
                    onDismissLoginModal = { startupViewModel.dismissLoginModal() },
                    onOpenPreviewLoginModal = { startupViewModel.openPreviewModal() },
                    onLoginSuccess = { startupViewModel.onLoginSuccess() },
                    showHelpInitially = showHelpInitially,
                )
            }
            is ValveRoute -> NavEntry(
                key = key,
                contentKey = key,
                metadata = emptyMap(),
            ) { route ->
                val valveRoute = route as ValveRoute
                ValveScreen(
                    deviceId = valveRoute.deviceId,
                    qrContent = valveRoute.qrContent,
                    onBack = {
                        navBackStack.removeLastOrNull()
                    },
                )
            }
            else -> error("未注册的路由: ${key::class.simpleName}")
        } as NavEntry<NavKey>
    }

    NavDisplay(
        backStack = navBackStack,
        modifier = modifier,
        entryProvider = entryProvider,
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        sceneStrategy = SinglePaneSceneStrategy(),
    )
}
