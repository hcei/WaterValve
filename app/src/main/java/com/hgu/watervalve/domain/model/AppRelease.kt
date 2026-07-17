package com.hgu.watervalve.domain.model

/**
 * 应用更新 Release 信息。
 *
 * 可由两条路径解析得到：
 * - 服务器自定义 JSON（`/api/update/info`，主源）→ 填充 [downloadUrls]/[networkDisk]
 * - GitHub API 响应（回退）→ [downloadUrls] 为空，下载时回退 [buildDownloadUrls]
 *
 * @param tagName              tag 名，e.g. "v1.0.2"
 * @param versionName          纯版本号，e.g. "1.0.2"（去 v 前缀）
 * @param name                 Release 标题
 * @param body                 Release 正文（changelog + 标记）
 * @param apkAssetUrl          GitHub asset 直链（主下载源；自定义 JSON 路径下取 downloadUrls 首项）
 * @param apkSize              APK 文件大小（bytes）
 * @param isPrerelease         是否为预发布
 * @param isForced             是否强制更新
 * @param minToleratedVersion  最低容忍版本号，默认 "0"
 * @param publishedAt          ISO 发布时间
 * @param downloadUrls         下载源列表（服务器下发，主源在前）；空时回退 buildDownloadUrls
 * @param networkDisk          网盘回退信息（蓝奏云等），下载失败时供用户手动复制
 * @param apkFilename          APK 文件名（日志/调试）
 */
data class AppRelease(
    val tagName: String,
    val versionName: String,
    val name: String,
    val body: String,
    val apkAssetUrl: String,
    val apkSize: Long,
    val isPrerelease: Boolean,
    val isForced: Boolean,
    val minToleratedVersion: String,
    val publishedAt: String,
    val downloadUrls: List<DownloadSource> = emptyList(),
    val networkDisk: NetworkDiskInfo? = null,
    val apkFilename: String? = null,
)

// ═══════════════════════════════════════════════════════════
// 自定义更新信息 DTO（/api/update/info，camelCase）
// ═══════════════════════════════════════════════════════════

/** 下载源（服务器自定义 JSON 用 + AppRelease 复用） */
data class DownloadSource(
    val label: String?,
    val url: String?,
)

/** 网盘回退信息 */
data class NetworkDiskInfo(
    val provider: String?,    // e.g. "蓝奏云"
    val url: String?,         // 网盘链接
    val password: String?,    // 提取码（可空）
    val note: String?,        // 提示语
)

/** GET /api/update/info 响应映射（自定义 JSON，camelCase，全可空以兼容字段缺失） */
data class UpdateInfoResponse(
    val version: String?,
    val versionName: String?,
    val tagName: String?,
    val name: String?,
    val body: String?,
    val isForced: Boolean?,
    val minToleratedVersion: String?,
    val isPrerelease: Boolean?,
    val publishedAt: String?,
    val apkSize: Long?,
    val apkFilename: String?,
    val downloadUrls: List<DownloadSource>?,
    val networkDisk: NetworkDiskInfo?,
)

// ═══════════════════════════════════════════════════════════
// GitHub REST API 响应映射（只取所需字段）
// ═══════════════════════════════════════════════════════════

/** GitHub Releases API 响应 */
data class GitHubReleaseResponse(
    val tag_name: String?,
    val name: String?,
    val body: String?,
    val prerelease: Boolean?,
    val published_at: String?,
    val assets: List<GitHubAsset>?,
)

data class GitHubAsset(
    val name: String?,
    val browser_download_url: String?,
    val size: Long?,
    val content_type: String?,
)
