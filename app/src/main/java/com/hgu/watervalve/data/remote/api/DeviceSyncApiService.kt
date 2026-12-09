package com.hgu.watervalve.data.remote.api

import com.hgu.watervalve.domain.model.Device
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

/**
 * 设备列表云端同步与用水统计 API 接口。
 *
 * 与 sync_server/main.py 后端通信。
 * Base URL 为 [com.hgu.watervalve.util.Constants.SYNC_SERVER_URL]。
 */
interface DeviceSyncApiService {

    /**
     * 获取指定用户的设备列表。
     * GET /api/devices/{userId}
     */
    @GET("api/devices/{userId}")
    suspend fun getDevices(
        @Path("userId") userId: String,
        @Header("X-Student-Id") studentId: String? = null,
    ): Response<List<Device>>

    /**
     * 全量替换指定用户的设备列表。
     * POST /api/devices/{userId}
     *
     * @param userId 用户 ID
     * @param body 设备列表包装（{ "devices": [...] }）
     */
    @POST("api/devices/{userId}")
    suspend fun saveDevices(
        @Path("userId") userId: String,
        @Body body: SyncDevicesRequest,
        @Header("X-Student-Id") studentId: String? = null,
    ): Response<Map<String, Any>>

    /**
     * 上报一次 App 内原生开阀页成功开阀事件。
     * POST /api/usage/{userId}
     */
    @POST("api/usage/{userId}")
    suspend fun reportUsage(
        @Path("userId") userId: String,
        @Body body: UsageReportRequest,
        @Header("X-Student-Id") studentId: String? = null,
    ): Response<Map<String, Any>>

    /**
     * 轻量实时核验账号状态与上报学号：封禁返回 403，正常返回 200。
     * GET /api/account/{userId}/status
     */
    @GET("api/account/{userId}/status")
    suspend fun getAccountStatus(
        @Path("userId") userId: String,
        @Header("X-Student-Id") studentId: String? = null,
    ): Response<Map<String, Any>>
}

/**
 * 设备同步请求体。
 */
data class SyncDevicesRequest(
    val devices: List<Device>,
)

/**
 * 原生开阀成功上报请求体。
 */
data class UsageReportRequest(
    val deviceId: String,
    val deviceName: String,
)
