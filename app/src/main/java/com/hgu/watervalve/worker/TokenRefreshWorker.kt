package com.hgu.watervalve.worker

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hgu.watervalve.BuildConfig
import com.hgu.watervalve.data.repository.AuthRepository
import com.hgu.watervalve.data.repository.UisTokenMissingException
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * WorkManager Worker：定期刷新 UWC Token。
 *
 * ## 触发时机
 * - 应用启动时（OneTimeWorkRequest + ExistingWorkPolicy.KEEP）
 * - 每 12 小时周期执行
 *
 * ## 策略
 * - 读取持久化的 UIS JWT（约 2 年有效）
 * - 调用 loginByToken → 获取新 UWC Token（约 1 天有效）
 * - 新的 UWC Token 写回 DataStore
 * - UWC Token 过期时可通过此 Worker 在后台静默刷新
 */
@HiltWorker
class TokenRefreshWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authRepository: AuthRepository,
) : CoroutineWorker(appContext, params) {

    companion object {
        const val TAG = "TokenRefreshWorker"
        const val WORK_NAME = "uwc_token_refresh"

        /**
         * 确保 12h 周期刷新任务已调度（使用 KEEP 策略幂等恢复）。
         * 供已登录态进入主页或重新登录成功后调用；未登录时不触发无效刷新。
         */
        fun enqueuePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodicWork = PeriodicWorkRequestBuilder<TokenRefreshWorker>(
                repeatInterval = 12,
                repeatIntervalTimeUnit = TimeUnit.HOURS,
            )
                .setConstraints(constraints)
                .addTag(TAG)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicWork,
            )
        }
    }

    override suspend fun doWork(): Result {
        if (BuildConfig.DEBUG) Log.d(TAG, "开始刷新 UWC Token...")

        return try {
            val result = authRepository.refreshUwcToken()
            result.fold(
                onSuccess = {
                    if (BuildConfig.DEBUG) Log.i(TAG, "UWC Token 刷新成功")
                    Result.success()
                },
                onFailure = { error ->
                    if (BuildConfig.DEBUG) {
                        Log.e(TAG, "UWC Token 刷新失败: ${error.message}", error)
                    } else {
                        Log.w(TAG, "UWC Token 刷新失败 (${error::class.simpleName})")
                    }
                    if (error is UisTokenMissingException) {
                        // UIS Token 缺失（已登出/被清除），重试无意义，等重新登录后恢复调度
                        Result.failure()
                    } else {
                        // 网络/服务端等临时性错误，标记为重试
                        Result.retry()
                    }
                },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "刷新异常: ${e.message}", e)
            } else {
                Log.w(TAG, "刷新异常 (${e::class.simpleName})")
            }
            Result.retry()
        }
    }
}
