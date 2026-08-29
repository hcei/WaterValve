package com.hgu.watervalve.data.repository

import org.junit.Assert.*
import org.junit.Test

/**
 * UpdateRepository 纯函数逻辑单元测试。
 *
 * 实际逻辑在 UpdateRepository.kt 顶层 [UpdateLogic]（UpdateRepository 构造依赖
 * UpdateApiService/Context 无法在 JVM 单测中实例化，故抽为顶层 object，委托调用）。
 *
 * 包含：
 * - isNewerVersion 版本比较
 * - buildDownloadUrls 多源下载 URL 构建（GitHub → Gitee → 代理，Gitee 资产命名规范）
 */
class UpdateRepositoryTest {

    // ═══════════════════════════════════════════════════════════
    // isNewerVersion 版本比较
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `newer latest version returns true`() {
        assertTrue(UpdateLogic.isNewerVersion("1.0.0", "1.0.1"))
    }

    @Test
    fun `older latest version returns false`() {
        assertFalse(UpdateLogic.isNewerVersion("1.0.1", "1.0.0"))
    }

    @Test
    fun `equal versions return false`() {
        assertFalse(UpdateLogic.isNewerVersion("1.0.0", "1.0.0"))
    }

    @Test
    fun `v prefixed current compares with plain latest`() {
        // "v" 前缀在比较前应被剥离
        assertTrue(UpdateLogic.isNewerVersion("v1.0.1", "1.0.2"))
    }

    @Test
    fun `unparseable current returns false`() {
        assertFalse(UpdateLogic.isNewerVersion("abc", "1.0.1"))
    }

    @Test
    fun `unparseable latest returns false`() {
        assertFalse(UpdateLogic.isNewerVersion("1.0.1", "abc"))
    }

    // ═══════════════════════════════════════════════════════════
    // buildDownloadUrls 多源下载 URL 构建
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `buildDownloadUrls returns three sources in order`() {
        val urls = UpdateLogic.buildDownloadUrls("v1.2.0", "https://github.com/x/y.apk")

        assertEquals(3, urls.size)
        // 顺序必须是 GitHub → Gitee → 代理
        assertEquals(listOf("GitHub", "Gitee", "代理"), urls.map { it.first })
    }

    @Test
    fun `buildDownloadUrls github source uses asset url as is`() {
        val urls = UpdateLogic.buildDownloadUrls("v1.2.0", "https://github.com/x/y.apk")

        assertEquals("https://github.com/x/y.apk", urls[0].second)
    }

    @Test
    fun `buildDownloadUrls gitee follows release asset naming convention`() {
        // Gitee 兜底资产命名规范：xiaohedida_v[版本号].apk，不是 app-debug.apk
        val urls = UpdateLogic.buildDownloadUrls("v1.2.0", "https://github.com/x/y.apk")

        val giteeUrl = urls[1].second
        assertTrue(
            "Gitee URL 应以 /xiaohedida_v1.2.0.apk 结尾，实际: $giteeUrl",
            giteeUrl.endsWith("/xiaohedida_v1.2.0.apk")
        )
    }

    @Test
    fun `buildDownloadUrls proxy url carries tag`() {
        val urls = UpdateLogic.buildDownloadUrls("v1.2.0", "https://github.com/x/y.apk")

        assertEquals(
            "https://hcei.pythonanywhere.com/api/release/apk?tag=v1.2.0",
            urls[2].second
        )
    }
}
