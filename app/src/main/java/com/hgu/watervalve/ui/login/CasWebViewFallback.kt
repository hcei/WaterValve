package com.hgu.watervalve.ui.login

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt
import com.hgu.watervalve.data.local.datastore.CasCookieBundle
import com.hgu.watervalve.data.remote.cas.CasCookieHarvester
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassModal
import com.hgu.watervalve.ui.glass.GlassModalBackdropController
import com.hgu.watervalve.ui.glass.GlassProgressBar
import com.hgu.watervalve.ui.glass.GlassSurface
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import com.hgu.watervalve.util.Constants

/**
 * 校园网页登录兜底（大尺寸圆角悬浮 Modal）：
 * - 使用原生硬件 `RoundedCornerShape(26.dp)` 裁剪，四周保留模糊设备列表边缘；
 * - **严禁**对 `WebView` 挂载 `glassHazeSource`；
 * - 加载 `CAS_LOGIN_URL` 前先清理全部旧 CAS/YKT Cookie 并 `flush()`，防止切号串用旧票；
 * - 强制 Chrome Android UA（`Constants.USER_AGENT`）与 `MIXED_CONTENT_NEVER_ALLOW`；
 * - 拦截 `?ticket=ST-` 后先 `flush()` 再由 [CasCookieHarvester] 回收 `CASTGC` / `SESSION` / `sudy_doubleLogin`。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CasWebViewFallbackModal(
    open: Boolean,
    isAuthenticating: Boolean,
    authenticatingText: String,
    backdropController: GlassModalBackdropController?,
    onBackToNative: () -> Unit,
    onDismissRequest: () -> Unit,
    onTicketIntercepted: (ticket: String, cookies: CasCookieBundle) -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isImeVisible = WindowInsets.isImeVisible
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    // 竖屏下为 WebView 提供稳定最小视口高度，即使带键盘切入也不会被 CAS 页 fixed 底栏压扁
    val fallbackMinViewportPx = remember(configuration.screenHeightDp, configuration.screenWidthDp, density) {
        if (configuration.screenHeightDp > configuration.screenWidthDp) {
            with(density) { (configuration.screenHeightDp * 0.66f).dp.roundToPx() }
        } else {
            0
        }
    }
    var cookiesCleared by remember(open) { mutableStateOf(false) }
    var loadProgress by remember(open) { mutableIntStateOf(0) }

    LaunchedEffect(open) {
        if (open) {
            keyboardController?.hide()
            cookiesCleared = false
            loadProgress = 0
            CasCookieHarvester.clearAllWebViewCookies()
            cookiesCleared = true
        }
    }

    val webShape = remember { RoundedCornerShape(26.dp) }

    GlassModal(
        open = open,
        onDismissRequest = onDismissRequest,
        title = "校园网页登录",
        subtitle = "返回可使用原生直连登录",
        leading = {
            val fill = if (glacier.isDark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.06f)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(fill)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onBackToNative,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回原生登录",
                    tint = glacier.textPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        dismissible = !isAuthenticating,
        showCloseButton = !isAuthenticating,
        shape = webShape,
        cornerRadiusHint = 26.dp,
        maxWidth = 460.dp,
        horizontalMargin = 12.dp,
        verticalMargin = if (isImeVisible) 6.dp else 12.dp,
        scrollableBody = false,
        backdropController = backdropController,
        modifier = Modifier.fillMaxHeight(if (isImeVisible) 1f else 0.86f),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部 Glisse 细进度条（加载完成自动隐去）
            if (!cookiesCleared || loadProgress in 1..99) {
                GlassProgressBar(
                    progress = if (!cookiesCleared) -1f else loadProgress / 100f,
                    height = 3.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                )
                Spacer(Modifier.height(4.dp))
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White),
            ) {
                if (cookiesCleared) {
                    HardenedCasWebView(
                        modifier = Modifier.fillMaxSize(),
                        fallbackMinViewportPx = fallbackMinViewportPx,
                        onProgressChanged = { loadProgress = it },
                        onTicketIntercepted = onTicketIntercepted,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(glacier.background),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.widthIn(max = 220.dp),
                        ) {
                            Text(
                                text = "正在准备安全登录环境…",
                                style = MaterialTheme.typography.bodySmall,
                                color = glacier.textSecondary,
                            )
                            Spacer(Modifier.height(10.dp))
                            GlassProgressBar(progress = -1f, height = 5.dp)
                        }
                    }
                }

                if (isAuthenticating) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.28f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        GlassSurface(
                            modifier = Modifier
                                .widthIn(min = 210.dp, max = 280.dp)
                                .padding(horizontal = 16.dp),
                            material = GlassMaterial.Regular,
                            useBackdropBlur = false,
                            shadowElevation = 12.dp,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = authenticatingText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = glacier.textPrimary,
                                )
                                Spacer(Modifier.height(12.dp))
                                GlassProgressBar(progress = -1f, height = 6.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HardenedCasWebView(
    modifier: Modifier,
    fallbackMinViewportPx: Int,
    onProgressChanged: (Int) -> Unit,
    onTicketIntercepted: (ticket: String, cookies: CasCookieBundle) -> Unit,
) {
    var scrollContainerRef by remember { mutableStateOf<WebViewportScrollView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            scrollContainerRef?.release()
            scrollContainerRef = null
        }
    }

    AndroidView(
        factory = { context ->
            val webView = WebView(context).apply {
                setBackgroundColor(AndroidColor.WHITE)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    fallbackMinViewportPx.takeIf { it > 0 } ?: ViewGroup.LayoutParams.MATCH_PARENT,
                )
                with(settings) {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    userAgentString = Constants.USER_AGENT
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = false
                    displayZoomControls = false
                    layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
                }

                webViewClient = FallbackCasWebViewClient { ticket ->
                    val harvested = CasCookieHarvester.harvestFromWebView()
                    onTicketIntercepted(ticket, harvested)
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgressChanged(newProgress)
                    }
                }

                addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(
                        v: View?, l: Int, t: Int, r: Int, b: Int,
                        ol: Int, ot: Int, or: Int, ob: Int,
                    ) {
                        if (width > 0 && height > 0) {
                            removeOnLayoutChangeListener(this)
                            loadUrl(Constants.CAS_LOGIN_URL)
                        }
                    }
                })
            }
            WebViewportScrollView(context, webView, fallbackMinViewportPx).also {
                scrollContainerRef = it
            }
        },
        update = { container ->
            container.updateFallbackMinViewportPx(fallbackMinViewportPx)
        },
        modifier = modifier,
    )
}

/**
 * 锁定内层 [WebView] 最小高度为无软键盘时的完整视口高度，防止学校 CAS 移动端页面
 * `position: fixed; bottom: 0` / `100vh` 底栏在呼出键盘后上浮遮挡密码框与登录按钮；
 * 容器收缩期间自动支持外层垂直滚动并将聚焦输入框平滑滚入可见区（零 JS Bridge 暴露）。
 */
private class WebViewportScrollView(
    context: Context,
    private val webView: WebView,
    private var fallbackMinViewportPx: Int,
) : ScrollView(context) {

    private var lastMeasuredWidthPx: Int = 0
    private var maxObservedHeightPx: Int = 0
    private var lastTouchY: Float = 0f
    private var pendingScrollRunnable: Runnable? = null

    init {
        setBackgroundColor(AndroidColor.WHITE)
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        isFillViewport = true
        isVerticalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(webView)
    }

    fun updateFallbackMinViewportPx(minPx: Int) {
        if (fallbackMinViewportPx != minPx) {
            fallbackMinViewportPx = minPx
            requestLayout()
        }
    }

    fun release() {
        pendingScrollRunnable?.let(::removeCallbacks)
        pendingScrollRunnable = null
        removeAllViews()
        webView.stopLoading()
        webView.destroy()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (w > 0 && h > 0) {
            if (lastMeasuredWidthPx != 0 && w != lastMeasuredWidthPx) {
                maxObservedHeightPx = h
            } else if (h > maxObservedHeightPx) {
                maxObservedHeightPx = h
            }
            lastMeasuredWidthPx = w
            val desired = targetWebHeight(h)
            val lp = webView.layoutParams
            if (lp != null && lp.height != desired) {
                lp.height = desired
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldh > 0 && h < oldh) {
            scheduleScrollFocusedInputIntoView()
        } else if (h >= targetWebHeight(h) && scrollY != 0) {
            scrollTo(0, 0)
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (webView.height <= height) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> lastTouchY = ev.y
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.y - lastTouchY
                val dir = if (dy < 0f) 1 else -1
                if (dy != 0f && webView.canScrollVertically(dir)) {
                    lastTouchY = ev.y
                    return false
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    private fun targetWebHeight(containerHeight: Int): Int =
        maxOf(containerHeight, maxObservedHeightPx, fallbackMinViewportPx)

    private fun scheduleScrollFocusedInputIntoView() {
        pendingScrollRunnable?.let(::removeCallbacks)
        val task = Runnable {
            if (!isAttachedToWindow || webView.height <= height) return@Runnable
            webView.evaluateJavascript(ACTIVE_INPUT_RATIO_JS) { raw ->
                val cleaned = raw?.trim()?.trim('"') ?: return@evaluateJavascript
                val parts = cleaned.split(',')
                if (parts.size != 2) return@evaluateJavascript
                val topRatio = parts[0].toFloatOrNull() ?: return@evaluateJavascript
                val bottomRatio = parts[1].toFloatOrNull() ?: return@evaluateJavascript
                if (!topRatio.isFinite() || !bottomRatio.isFinite()) return@evaluateJavascript

                val visibleH = height
                val maxScroll = (webView.height - visibleH).coerceAtLeast(0)
                if (maxScroll <= 0) return@evaluateJavascript

                val density = resources.displayMetrics.density
                val topReservePx = 28f * density
                val bottomReservePx = 88f * density
                val inputTopPx = topRatio * webView.height
                val inputBottomPx = bottomRatio * webView.height

                var desiredY = scrollY.toFloat()
                if (inputBottomPx + bottomReservePx > desiredY + visibleH) {
                    desiredY = inputBottomPx + bottomReservePx - visibleH
                }
                if (inputTopPx - topReservePx < desiredY) {
                    desiredY = inputTopPx - topReservePx
                }
                smoothScrollTo(0, desiredY.roundToInt().coerceIn(0, maxScroll))
            }
        }
        pendingScrollRunnable = task
        postDelayed(task, 80L)
    }

    companion object {
        private const val ACTIVE_INPUT_RATIO_JS =
            "(function(){var e=document.activeElement;if(!e)return '';" +
                "var t=(e.tagName||'').toUpperCase();" +
                "if(t!=='INPUT'&&t!=='TEXTAREA'&&t!=='SELECT'&&!e.isContentEditable)return '';" +
                "var r=e.getBoundingClientRect(),h=window.innerHeight||1;" +
                "return (r.top/h)+','+(r.bottom/h);})();"
    }
}

private class FallbackCasWebViewClient(
    private val onTicket: (String) -> Unit,
) : WebViewClient() {

    private var ticketConsumed = false

    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        val url = request?.url?.toString() ?: return false
        if (tryInterceptTicket(view, url)) return true
        return !isAllowedNavigationUrl(url)
    }

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        val safeUrl = url ?: return false
        if (tryInterceptTicket(view, safeUrl)) return true
        return !isAllowedNavigationUrl(safeUrl)
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (!url.isNullOrBlank()) {
            tryInterceptTicket(view, url)
        }
    }

    private fun tryInterceptTicket(view: WebView?, url: String): Boolean {
        if (ticketConsumed) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val queryTicket = runCatching { uri.getQueryParameter("ticket") }.getOrNull()
        val fragmentTicket = uri.fragment
            ?.takeIf { it.contains("ticket=") }
            ?.let { frag ->
                val queryPart = frag.substringAfter('?', frag)
                runCatching { Uri.parse("https://localhost/?$queryPart").getQueryParameter("ticket") }.getOrNull()
            }
        val ticketParam = (queryTicket ?: fragmentTicket)?.trim().orEmpty()
        if (ticketParam.startsWith("ST-")) {
            ticketConsumed = true
            view?.stopLoading()
            onTicket(ticketParam)
            return true
        }
        return false
    }

    private fun isAllowedNavigationUrl(url: String): Boolean {
        if (url.equals("about:blank", ignoreCase = true)) return true
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host == Constants.CAS_HOST ||
            host == Constants.YKT_HOST ||
            host == Constants.WEBVPN_HOST ||
            host.endsWith(".hgu.edu.cn")
    }
}
