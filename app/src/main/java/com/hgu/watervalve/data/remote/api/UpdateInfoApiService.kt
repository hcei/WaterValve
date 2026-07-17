package com.hgu.watervalve.data.remote.api

import com.hgu.watervalve.domain.model.UpdateInfoResponse
import retrofit2.Response
import retrofit2.http.GET

/**
 * 自定义更新信息 API（PythonAnywhere `/api/update/info`）。
 *
 * 挂在 `@SyncClient` Retrofit（baseUrl = SYNC_SERVER_URL）。
 */
interface UpdateInfoApiService {

    /**
     * 获取自定义更新信息。
     *
     * @return 200 → [UpdateInfoResponse]；404 → 暂无更新信息（调用方回退 GitHub API）
     */
    @GET("api/update/info")
    suspend fun getUpdateInfo(): Response<UpdateInfoResponse>
}
