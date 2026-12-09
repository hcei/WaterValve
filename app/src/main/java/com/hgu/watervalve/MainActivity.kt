package com.hgu.watervalve

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.hgu.watervalve.BuildConfig
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.ui.StartupViewModel
import com.hgu.watervalve.ui.glass.MenuGlassTuning
import com.hgu.watervalve.ui.glass.ModalGlassTuning
import com.hgu.watervalve.ui.glass.TabBarGlassTuning
import com.hgu.watervalve.ui.glass.TransitionGlassTuning
import com.hgu.watervalve.ui.glass.shouldHydrateGlassTuning
import com.hgu.watervalve.ui.navigation.AppNavigation
import com.hgu.watervalve.ui.theme.WaterValveTheme
import com.hgu.watervalve.widget.ValveWidget
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var sessionManager: SessionManager

    private val startupViewModel: StartupViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            dispatchDeepLinkIfPresent(intent)
        }

        // 仅轻量读取无加密 ui_prefs（防玻璃调参与简化模式首帧闪跳）；
        // 敏感认证凭据解密与 5 秒 TGC 静默续签全部由 StartupViewModel 在 Dispatchers.IO 异步执行。
        val initialSimplifiedGlass = runBlocking {
            sessionManager.preloadUiPrefs().also {
                if (shouldHydrateGlassTuning(BuildConfig.DEBUG)) {
                    TabBarGlassTuning.hydrateOnce(sessionManager.cachedTabBarTuning)
                    MenuGlassTuning.hydrateOnce(sessionManager.cachedMenuTuning)
                    TransitionGlassTuning.hydrateOnce(sessionManager.cachedTransitionTuning)
                    ModalGlassTuning.hydrateOnce(sessionManager.cachedModalTuning)
                }
            }
        }

        setContent {
            val simplifiedGlass by sessionManager.simplifiedGlass.collectAsState(
                initial = initialSimplifiedGlass,
            )
            WaterValveTheme(simplifiedGlass = simplifiedGlass) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppNavigation(
                        startupViewModel = startupViewModel,
                        sessionManager = sessionManager,
                    )
                }
            }
        }
    }

    /**
     * Widget 点击复用已有 Activity 时（singleTop），仅向 [StartupViewModel] 推入 Deep-Link，
     * 不重建 Compose 树与 Shader。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchDeepLinkIfPresent(intent)
    }

    private fun dispatchDeepLinkIfPresent(intent: Intent?) {
        val deviceId = intent?.getStringExtra(ValveWidget.EXTRA_DEVICE_ID)
        if (!deviceId.isNullOrBlank()) {
            val qrContent = intent.getStringExtra(ValveWidget.EXTRA_QR_CONTENT) ?: ""
            intent.removeExtra(ValveWidget.EXTRA_DEVICE_ID)
            intent.removeExtra(ValveWidget.EXTRA_QR_CONTENT)
            startupViewModel.emitDeepLink(deviceId = deviceId, qrContent = qrContent)
        }
    }
}
