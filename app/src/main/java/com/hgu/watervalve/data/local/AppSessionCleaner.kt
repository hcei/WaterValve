package com.hgu.watervalve.data.local

import android.content.Context
import android.webkit.WebStorage
import androidx.glance.appwidget.updateAll
import androidx.work.WorkManager
import com.hgu.watervalve.data.local.db.DeviceDao
import com.hgu.watervalve.data.local.db.WaterRecordDao
import com.hgu.watervalve.data.remote.cas.CasCookieHarvester
import com.hgu.watervalve.data.repository.AuthRepository
import com.hgu.watervalve.widget.ValveDirectWidget
import com.hgu.watervalve.widget.ValveDirectWidgetStore
import com.hgu.watervalve.widget.ValveWidget
import com.hgu.watervalve.worker.TokenRefreshWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android 应用级原子退登清理器（与纯 Kotlin [AuthRepository] 解耦）。
 *
 * 清理边界：
 * - 采集 WebView `cas.hgu.edu.cn` Cookie 快照交 [AuthRepository.logoutFromAuth]（推进 `sessionEpoch`、异步 CAS 注销、清加密会话键）；
 * - 取消 [TokenRefreshWorker] 周期刷新；
 * - 清空 Room `DeviceDao` 与 `WaterRecordDao`、删除 `cacheDir` 临时缓存；
 * - 主线程带 2 秒超时等待 `CookieManager.removeAllCookies` + `flush()` 与 `WebStorage.deleteAllData()` 真正落盘；
 * - **刻意保留** `LoginAttemptGuard` 防锁号风控计数（防退登绕过冷却）；
 * - **永远不清空** 独立 `ui_prefs` 外观与液态玻璃调参。
 */
@Singleton
class AppSessionCleaner @Inject constructor(
    private val authRepository: AuthRepository,
    private val deviceDao: DeviceDao,
    private val waterRecordDao: WaterRecordDao,
    @ApplicationContext private val appContext: Context,
) {

    /**
     * 原子执行完整退登清理；必须在不可取消上下文中运行，确保落盘后再切换 UI 状态。
     *
     * @param keepStudentId `true` 保留 `remembered_student_id` 以便下次预填；`false` 一并清除学号。
     */
    suspend fun clearSession(keepStudentId: Boolean) {
        withContext(NonCancellable + Dispatchers.IO) {
            // 1. 先采集 WebView 中可能存在的 CAS Cookie 快照
            val webCasSnapshot = runCatching {
                CasCookieHarvester.harvestFromWebView()
            }.getOrNull()

            // 2. 认证层退登：推进 sessionEpoch + 异步通知 CAS 注销 + 清加密凭据与内存 CookieJar（永不清 ui_prefs）
            authRepository.logoutFromAuth(
                keepStudentId = keepStudentId,
                extraWebViewCookies = webCasSnapshot,
            )

            // 3. 取消后台 12h 周期刷新任务
            runCatching {
                WorkManager.getInstance(appContext).cancelUniqueWork(TokenRefreshWorker.WORK_NAME)
            }

            // 4. 清空本地 Room 设备与用水记录、清理直开小组件绑定与缓存目录（保留 LoginAttemptGuard 与 ui_prefs）
            runCatching { deviceDao.deleteAll() }
            runCatching { waterRecordDao.deleteAll() }
            runCatching { ValveDirectWidgetStore.clearAll(appContext) }
            runCatching { ValveDirectWidget().updateAll(appContext) }
            runCatching { ValveWidget().updateAll(appContext) }
            runCatching { appContext.cacheDir.deleteRecursively() }

            // 5. 切回主线程，等待 WebView Cookie 与 WebStorage 清理落盘（上限 2 秒）
            clearWebViewStateWithTimeout()
        }
    }

    private suspend fun clearWebViewStateWithTimeout() {
        withContext(NonCancellable + Dispatchers.Main) {
            CasCookieHarvester.clearAllWebViewCookies(WEBVIEW_CLEAR_TIMEOUT_MS)
            runCatching { WebStorage.getInstance().deleteAllData() }
        }
    }

    companion object {
        private const val WEBVIEW_CLEAR_TIMEOUT_MS: Long = 2_000L
    }
}
