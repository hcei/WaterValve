package com.hgu.watervalve.ui.login

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.hgu.watervalve.ui.glass.GlassButton
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassModal
import com.hgu.watervalve.ui.glass.GlassModalBackdropController
import com.hgu.watervalve.ui.glass.GlassProgressBar
import com.hgu.watervalve.ui.glass.GlassSwapText
import com.hgu.watervalve.ui.glass.GlassTokens
import com.hgu.watervalve.ui.glass.LocalGlassSettings
import com.hgu.watervalve.ui.theme.LocalGlacierColors

private enum class PreviewLoginVariant(val label: String) {
    Credentials("账密"),
    Captcha("验证码"),
    Sms("短信"),
}

/**
 * 悬浮式 Glisse `Modal` 原生登录浮层（挂载至主壳层同 Window [GlassOverlayHost]）：
 * - 经典三段式：`Header`（左水滴/返回 + 标题，右正圆 `×`）+ 独立可滚动 `Body`（上滑顶部 `48.dp` 柔化渐隐）+ `Footer`（全宽主钮 + 网页登录）；
 * - 允许关闭进入只读预览态；
 * - 短信二次认证在**同一 Modal 内**平滑切步（单一不可见 `BasicTextField` + 6 格视觉槽，不绑 `ContentType.Password`）；
 * - 网页登录兜底切至大尺寸 `RoundedCornerShape(26.dp)` 硬件圆角悬浮 Modal；
 * - 支持 `previewMode = true`（开发者选项查看真实模糊设备列表与 3 态排版，不触碰真实会话）。
 */
@Composable
fun LoginModalOverlay(
    open: Boolean,
    networkRetryBanner: Boolean,
    resetTick: Int,
    backdropController: GlassModalBackdropController,
    onDismissRequest: () -> Unit,
    onLoginSuccess: () -> Unit,
    previewMode: Boolean = false,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val realState by viewModel.state.collectAsState()

    var lastConsumedSuccess by remember { mutableIntStateOf(realState.authSuccessVersion) }
    var lastResetTick by remember { mutableIntStateOf(resetTick) }

    // 开发者预览独立模拟态（绝不修改真实 ViewModel / 发起网络请求）
    var previewVariant by remember(open, previewMode) { mutableStateOf(PreviewLoginVariant.Credentials) }
    var previewId by remember(open, previewMode) { mutableStateOf("2023100888") }
    var previewPwd by remember(open, previewMode) { mutableStateOf("") }
    var previewPwdVisible by remember(open, previewMode) { mutableStateOf(false) }
    var previewCaptcha by remember(open, previewMode) { mutableStateOf("") }
    var previewSms by remember(open, previewMode) { mutableStateOf("482") }

    LaunchedEffect(networkRetryBanner, previewMode) {
        if (!previewMode) {
            viewModel.syncNetworkRetryBanner(networkRetryBanner)
        }
    }

    LaunchedEffect(resetTick) {
        if (resetTick != lastResetTick) {
            lastResetTick = resetTick
            viewModel.resetForFreshLogin(networkRetryBanner = networkRetryBanner)
        }
    }

    LaunchedEffect(realState.authSuccessVersion, previewMode) {
        if (!previewMode && realState.authSuccessVersion > lastConsumedSuccess) {
            lastConsumedSuccess = realState.authSuccessVersion
            onLoginSuccess()
        }
    }

    LaunchedEffect(open, previewMode) {
        if (!open && !previewMode) {
            viewModel.onModalDismissed()
        }
    }

    val isWebFallback = !previewMode && open && realState.step == LoginStep.WebFallback
    val isNativeModalOpen = open && !isWebFallback
    val isSmsStep = if (previewMode) {
        previewVariant == PreviewLoginVariant.Sms
    } else {
        realState.step == LoginStep.SmsVerify
    }

    val nativeScrollState = rememberScrollState()
    LaunchedEffect(isSmsStep, previewVariant) {
        nativeScrollState.scrollTo(0)
    }

    val passwordFocusRequester = remember { FocusRequester() }

    val modalTitle = if (isSmsStep) "短信验证" else "校园认证"
    val modalSubtitle = when {
        previewMode && isSmsStep -> "预览 · 138****8888"
        previewMode -> "开发者预览 · 不触发真实登录"
        isSmsStep -> {
            val phone = realState.smsInfo?.phone.orEmpty()
            if (phone.isNotBlank()) "验证码已发至 $phone" else "二次身份安全确认"
        }
        else -> "河北地质大学统一身份认证"
    }

    GlassModal(
        open = isNativeModalOpen,
        onDismissRequest = {
            if (previewMode || !realState.isAuthenticating) {
                onDismissRequest()
            }
        },
        title = modalTitle,
        subtitle = modalSubtitle,
        leading = {
            if (isSmsStep) {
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
                            onClick = {
                                if (previewMode) {
                                    previewVariant = PreviewLoginVariant.Credentials
                                } else if (!realState.isAuthenticating) {
                                    viewModel.backFromSmsToCredentials()
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回账密登录",
                        tint = glacier.textPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(glacier.primary.copy(alpha = if (glacier.isDark) 0.22f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WaterDrop,
                        contentDescription = null,
                        tint = glacier.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        dismissible = previewMode || !realState.isAuthenticating,
        showCloseButton = previewMode || !realState.isAuthenticating,
        scrollState = nativeScrollState,
        backdropController = backdropController,
        footer = {
            if (isSmsStep) {
                val canSubmit = if (previewMode) {
                    true
                } else {
                    !realState.isAuthenticating && realState.smsCode.length == LoginViewModel.SMS_CODE_LENGTH
                }
                val buttonText = when {
                    previewMode -> "验证并登录（预览）"
                    realState.isAuthenticating -> realState.authenticatingText
                    else -> "验证并登录"
                }
                ModalPrimaryCtaButton(
                    text = buttonText,
                    enabled = canSubmit,
                    loading = !previewMode && realState.isAuthenticating,
                    onClick = {
                        if (!previewMode) viewModel.submitSmsCode()
                    },
                )
            } else {
                val cooldown = if (previewMode) 0 else realState.cooldownSeconds
                val blockedSame = !previewMode && realState.samePasswordBlocked
                val isBusy = !previewMode && realState.isAuthenticating
                val canSubmit = if (previewMode) {
                    true
                } else {
                    !isBusy &&
                        cooldown <= 0 &&
                        !blockedSame &&
                        realState.studentId.isNotBlank() &&
                        realState.password.isNotEmpty() &&
                        (!realState.captchaRequired || realState.captchaCode.isNotBlank())
                }
                val buttonText = when {
                    previewMode -> "安全登录（预览）"
                    isBusy -> realState.authenticatingText
                    cooldown > 0 -> "请 ${cooldown}s 后重试"
                    else -> "安全登录"
                }
                ModalPrimaryCtaButton(
                    text = buttonText,
                    enabled = canSubmit,
                    loading = isBusy,
                    onClick = {
                        if (!previewMode) viewModel.submitCredentials()
                    },
                )
            }

            Spacer(Modifier.height(10.dp))

            // 弱化次链接：使用校园网页登录 ↗
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(
                            enabled = !previewMode && !realState.isAuthenticating,
                            role = Role.Button,
                            onClick = { viewModel.openWebFallback() },
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val accent = if (!previewMode && realState.suggestWebFallback) {
                        glacier.primary
                    } else {
                        glacier.textSecondary
                    }
                    Text(
                        text = "使用校园网页登录",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (!previewMode && realState.suggestWebFallback) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Medium
                        },
                        color = accent.copy(alpha = if (previewMode) 0.65f else 0.92f),
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = accent.copy(alpha = if (previewMode) 0.65f else 0.85f),
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        },
    ) {
        if (previewMode) {
            PreviewVariantSwitcher(
                selected = previewVariant,
                onSelect = { previewVariant = it },
            )
            Spacer(Modifier.height(14.dp))
        }

        AnimatedContent(
            targetState = isSmsStep,
            transitionSpec = {
                if (settings.reduceMotion) {
                    fadeIn(tween(120)) togetherWith fadeOut(tween(100))
                } else {
                    val dir = if (targetState) 1 else -1
                    (fadeIn(tween(200)) + slideInHorizontally(tween(220)) { dir * (it / 4) })
                        .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(180)) { -dir * (it / 4) })
                }
            },
            label = "loginModalStep",
        ) { smsActive ->
            if (!smsActive) {
                CredentialsStepBody(
                    studentId = if (previewMode) previewId else realState.studentId,
                    password = if (previewMode) previewPwd else realState.password,
                    passwordVisible = if (previewMode) previewPwdVisible else realState.passwordVisible,
                    captchaRequired = if (previewMode) previewVariant == PreviewLoginVariant.Captcha else realState.captchaRequired,
                    captchaCode = if (previewMode) previewCaptcha else realState.captchaCode,
                    captchaBytes = if (previewMode) null else realState.captchaBytes,
                    captchaLoading = !previewMode && realState.captchaLoading,
                    isAuthenticating = !previewMode && realState.isAuthenticating,
                    networkRetryBanner = !previewMode && realState.networkRetryBanner,
                    errorMessage = if (previewMode && previewVariant == PreviewLoginVariant.Captcha) {
                        "示例提示：请输入图形验证码后继续"
                    } else if (previewMode) {
                        null
                    } else {
                        realState.errorMessage
                    },
                    cooldownSeconds = if (previewMode) 0 else realState.cooldownSeconds,
                    previewMode = previewMode,
                    passwordFocusRequester = passwordFocusRequester,
                    onInputFocused = { if (!previewMode) viewModel.onInputFocused() },
                    onStudentIdChanged = { if (previewMode) previewId = it else viewModel.onStudentIdChanged(it) },
                    onPasswordChanged = { if (previewMode) previewPwd = it else viewModel.onPasswordChanged(it) },
                    onTogglePasswordVisible = {
                        if (previewMode) previewPwdVisible = !previewPwdVisible else viewModel.togglePasswordVisible()
                    },
                    onCaptchaCodeChanged = { if (previewMode) previewCaptcha = it else viewModel.onCaptchaCodeChanged(it) },
                    onRefreshCaptcha = { if (!previewMode) viewModel.refreshCaptcha() },
                    onRetryReconnect = { if (!previewMode) viewModel.retryTgcReconnect() },
                    onSubmit = { if (!previewMode) viewModel.submitCredentials() },
                )
            } else {
                SmsVerifyStepBody(
                    phone = if (previewMode) "138****8888" else realState.smsInfo?.phone.orEmpty(),
                    code = if (previewMode) previewSms else realState.smsCode,
                    countdownSeconds = if (previewMode) 42 else realState.smsCountdownSeconds,
                    isSending = !previewMode && realState.smsSending,
                    isAuthenticating = !previewMode && realState.isAuthenticating,
                    errorMessage = if (previewMode) null else realState.smsError,
                    onCodeChanged = {
                        if (previewMode) {
                            previewSms = it.filter { ch -> ch.isDigit() }.take(LoginViewModel.SMS_CODE_LENGTH)
                        } else {
                            viewModel.onSmsCodeChanged(it)
                        }
                    },
                    onResend = { if (!previewMode) viewModel.resendSmsCode() },
                )
            }
        }
    }

    // 网页登录兜底（大尺寸圆角悬浮 Modal，按 channel 聚合共享 backdropController 避免模糊闪烁或残留）
    CasWebViewFallbackModal(
        open = isWebFallback,
        isAuthenticating = realState.isAuthenticating,
        authenticatingText = realState.authenticatingText,
        backdropController = backdropController,
        onBackToNative = { viewModel.backFromWebFallback() },
        onDismissRequest = {
            if (!realState.isAuthenticating) {
                onDismissRequest()
            }
        },
        onTicketIntercepted = { ticket, cookies ->
            viewModel.onTicketReceived(ticket, cookies)
        },
    )
}

@Composable
private fun PreviewVariantSwitcher(
    selected: PreviewLoginVariant,
    onSelect: (PreviewLoginVariant) -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val trackBg = if (glacier.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(trackBg)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (variant in PreviewLoginVariant.entries) {
            val active = variant == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(
                        if (active) {
                            if (glacier.isDark) glacier.primary.copy(alpha = 0.28f) else Color.White
                        } else {
                            Color.Transparent
                        },
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(variant) },
                    )
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = variant.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) glacier.primary else glacier.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun CredentialsStepBody(
    studentId: String,
    password: String,
    passwordVisible: Boolean,
    captchaRequired: Boolean,
    captchaCode: String,
    captchaBytes: ByteArray?,
    captchaLoading: Boolean,
    isAuthenticating: Boolean,
    networkRetryBanner: Boolean,
    errorMessage: String?,
    cooldownSeconds: Int,
    previewMode: Boolean,
    passwordFocusRequester: FocusRequester,
    onInputFocused: () -> Unit,
    onStudentIdChanged: (String) -> Unit,
    onPasswordChanged: (String) -> Unit,
    onTogglePasswordVisible: () -> Unit,
    onCaptchaCodeChanged: (String) -> Unit,
    onRefreshCaptcha: () -> Unit,
    onRetryReconnect: () -> Unit,
    onSubmit: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current

    Column(modifier = Modifier.fillMaxWidth()) {
        // 断网保留健康 CASTGC 横幅
        AnimatedVisibility(
            visible = networkRetryBanner,
            enter = if (settings.reduceMotion) fadeIn(tween(0)) else expandVertically(tween(200)) + fadeIn(tween(160)),
            exit = if (settings.reduceMotion) fadeOut(tween(0)) else shrinkVertically(tween(180)) + fadeOut(tween(120)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(glacier.primary.copy(alpha = if (glacier.isDark) 0.16f else 0.10f))
                        .border(
                            width = 0.8.dp,
                            color = glacier.primary.copy(alpha = 0.28f),
                            shape = RoundedCornerShape(14.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiOff,
                        contentDescription = null,
                        tint = glacier.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "网络暂不可用，通行证已保留",
                        style = MaterialTheme.typography.bodySmall,
                        color = glacier.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    GlassButton(
                        onClick = onRetryReconnect,
                        enabled = !isAuthenticating,
                        material = GlassMaterial.Tinted,
                        tintColor = glacier.primary,
                        useBackdropBlur = false,
                        shadowElevation = 0.dp,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "重连",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }

        // 学号 / 工号（Compose 1.9.5 ContentType.Username + 聚焦懒预热）
        GlisseTextField(
            value = studentId,
            onValueChange = onStudentIdChanged,
            placeholder = "学号 / 工号",
            leadingIcon = Icons.Outlined.Person,
            enabled = !isAuthenticating,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Next,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(
                onNext = { passwordFocusRequester.requestFocus() },
            ),
            modifier = Modifier.fillMaxWidth(),
            textFieldModifier = Modifier
                .semantics { contentType = ContentType.Username }
                .onFocusChanged { if (it.isFocused) onInputFocused() },
            trailing = if (studentId.isNotEmpty() && !isAuthenticating) {
                {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = { onStudentIdChanged("") },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清除学号",
                            tint = glacier.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            } else {
                null
            },
        )

        Spacer(Modifier.height(12.dp))

        // 统一身份认证密码（ContentType.Password）
        GlisseTextField(
            value = password,
            onValueChange = onPasswordChanged,
            placeholder = "统一身份认证密码",
            leadingIcon = Icons.Outlined.Lock,
            enabled = !isAuthenticating,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = if (captchaRequired) ImeAction.Next else ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(
                onDone = { if (!captchaRequired) onSubmit() },
            ),
            modifier = Modifier.fillMaxWidth(),
            textFieldModifier = Modifier
                .focusRequester(passwordFocusRequester)
                .semantics { contentType = ContentType.Password }
                .onFocusChanged { if (it.isFocused) onInputFocused() },
            trailing = {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = onTogglePasswordVisible,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                        tint = glacier.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )

        // 内联图形验证码行（captchaRequired 独立保持，修改密码不误重置）
        AnimatedVisibility(
            visible = captchaRequired,
            enter = if (settings.reduceMotion) fadeIn(tween(0)) else expandVertically(tween(200)) + fadeIn(tween(160)),
            exit = if (settings.reduceMotion) fadeOut(tween(0)) else shrinkVertically(tween(180)) + fadeOut(tween(120)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GlisseTextField(
                        value = captchaCode,
                        onValueChange = onCaptchaCodeChanged,
                        placeholder = "图形验证码",
                        leadingIcon = Icons.Outlined.Pin,
                        enabled = !isAuthenticating,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                            autoCorrectEnabled = false,
                        ),
                        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                        modifier = Modifier.weight(1f),
                    )

                    // 白底高对比圆角柔边托盘（确保深色模式下深色字符依然清晰）
                    val bitmap = remember(captchaBytes) {
                        captchaBytes?.let { bytes ->
                            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .height(50.dp)
                            .width(108.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .border(
                                width = 1.dp,
                                color = if (glacier.isDark) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable(enabled = !isAuthenticating && !captchaLoading, onClick = onRefreshCaptcha),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            bitmap != null -> Image(
                                bitmap = bitmap,
                                contentDescription = "点击刷新图形验证码",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            previewMode -> Text(
                                text = "7K4M",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 3.sp,
                                ),
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0A4A8A),
                            )
                            else -> Text(
                                text = if (captchaLoading) "加载中" else "点击刷新",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF53647A),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(3.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.36f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新验证码",
                                tint = Color.White,
                                modifier = Modifier.size(11.dp),
                            )
                        }
                    }
                }
            }
        }

        // 错误 / 防锁号冷却提示条
        AnimatedVisibility(
            visible = !errorMessage.isNullOrBlank() || cooldownSeconds > 0,
            enter = if (settings.reduceMotion) fadeIn(tween(0)) else expandVertically(tween(180)) + fadeIn(tween(140)),
            exit = if (settings.reduceMotion) fadeOut(tween(0)) else shrinkVertically(tween(160)) + fadeOut(tween(120)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(12.dp))
                val msgText = buildString {
                    if (!errorMessage.isNullOrBlank()) {
                        append(errorMessage)
                    } else if (cooldownSeconds > 0) {
                        append("为防账号被锁定，请 ${cooldownSeconds} 秒后重试")
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(glacier.destructive.copy(alpha = if (glacier.isDark) 0.16f else 0.09f))
                        .border(
                            width = 0.8.dp,
                            color = glacier.destructive.copy(alpha = 0.28f),
                            shape = RoundedCornerShape(13.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = glacier.destructive,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = msgText,
                        style = MaterialTheme.typography.bodySmall,
                        color = glacier.destructive,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 认证中 Glisse 流动进度条
        AnimatedVisibility(
            visible = isAuthenticating,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(120)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(12.dp))
                GlassProgressBar(progress = -1f, height = 5.dp)
            }
        }

        Spacer(Modifier.height(14.dp))

        // 极简隐私声明
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Shield,
                contentDescription = null,
                tint = glacier.textSecondary.copy(alpha = 0.72f),
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = "密码经本机硬件加密 · 不留存明文",
                style = MaterialTheme.typography.labelSmall,
                color = glacier.textSecondary.copy(alpha = 0.78f),
            )
        }
    }
}

/**
 * 短信二次认证内联步骤（同 Modal 平滑切步）：
 * 单一不可见 [BasicTextField] + 6 格高亮视觉槽，显式**不绑定** `ContentType.Password` 防系统弹窗提示存密码。
 */
@Composable
private fun SmsVerifyStepBody(
    phone: String,
    code: String,
    countdownSeconds: Int,
    isSending: Boolean,
    isAuthenticating: Boolean,
    errorMessage: String?,
    onCodeChanged: (String) -> Unit,
    onResend: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val otpFocus = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    LaunchedEffect(Unit) {
        runCatching { otpFocus.requestFocus() }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (phone.isNotBlank()) {
                "学校统一认证已开启二次校验，请输入发送至 $phone 的 6 位短信验证码"
            } else {
                "学校统一认证已开启二次校验，请输入 6 位短信验证码"
            },
            style = MaterialTheme.typography.bodySmall,
            color = glacier.textSecondary,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(18.dp))

        // 单一不可见 BasicTextField + 6 格高亮视觉槽（保留完整粘贴与 OTP 自动填充）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { runCatching { otpFocus.requestFocus() } },
                ),
            contentAlignment = Alignment.Center,
        ) {
            BasicTextField(
                value = code,
                onValueChange = onCodeChanged,
                enabled = !isAuthenticating,
                singleLine = true,
                interactionSource = interactionSource,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                cursorBrush = SolidColor(Color.Transparent),
                textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .alpha(0.01f)
                    .focusRequester(otpFocus),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (i in 0 until LoginViewModel.SMS_CODE_LENGTH) {
                    val ch = code.getOrNull(i)?.toString().orEmpty()
                    val isActiveSlot = focused && (i == code.length || (code.length == LoginViewModel.SMS_CODE_LENGTH && i == 5))
                    val slotBg = if (glacier.isDark) {
                        Color.White.copy(alpha = if (ch.isNotEmpty()) 0.12f else 0.06f)
                    } else {
                        Color.White.copy(alpha = if (ch.isNotEmpty()) 0.92f else 0.68f)
                    }
                    val borderColor = when {
                        !errorMessage.isNullOrBlank() -> glacier.destructive.copy(alpha = 0.72f)
                        isActiveSlot -> glacier.primary
                        ch.isNotEmpty() -> glacier.primary.copy(alpha = 0.45f)
                        glacier.isDark -> Color.White.copy(alpha = 0.16f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(slotBg)
                            .border(
                                width = if (isActiveSlot) 1.6.dp else 1.dp,
                                color = borderColor,
                                shape = RoundedCornerShape(14.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = ch,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = glacier.textPrimary,
                        )
                    }
                }
            }
        }

        if (isSending || isAuthenticating) {
            Spacer(Modifier.height(14.dp))
            GlassProgressBar(progress = -1f, height = 5.dp)
        }

        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = glacier.destructive,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(14.dp))

        val canResend = !isSending && !isAuthenticating && countdownSeconds <= 0
        Text(
            text = when {
                isSending -> "正在发送短信验证码…"
                countdownSeconds > 0 -> "${countdownSeconds} 秒后可重新发送"
                else -> "重新发送验证码"
            },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (canResend) FontWeight.SemiBold else FontWeight.Medium,
            color = if (canResend) glacier.primary else glacier.textSecondary,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = canResend, role = Role.Button, onClick = onResend)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** 冰川液态玻璃风格原生输入框（聚焦 `1.5.dp` 主水蓝描边，零嵌套模糊）。 */
@Composable
private fun GlisseTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
    textFieldModifier: Modifier = Modifier,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailing: (@Composable () -> Unit)? = null,
) {
    val glacier = LocalGlacierColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    val containerBg = if (glacier.isDark) {
        Color.White.copy(alpha = if (focused) 0.11f else 0.07f)
    } else {
        Color.White.copy(alpha = if (focused) 0.94f else 0.72f)
    }
    val borderColor = when {
        focused -> glacier.primary
        glacier.isDark -> Color.White.copy(alpha = 0.16f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.92f)
    }

    Row(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(containerBg)
            .border(
                width = if (focused) 1.5.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(15.dp),
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = leadingIcon,
            contentDescription = null,
            tint = if (focused) glacier.primary else glacier.textSecondary,
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = glacier.textSecondary.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                interactionSource = interactionSource,
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                cursorBrush = SolidColor(glacier.primary),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = glacier.textPrimary,
                ),
                modifier = textFieldModifier.fillMaxWidth(),
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            trailing()
        }
    }
}

/** `52.dp` 全宽冰川水蓝胶囊主按钮（`0.97f` 弹簧按压缩放，尊重 `reduceMotion`）。 */
@Composable
private fun ModalPrimaryCtaButton(
    text: String,
    enabled: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !settings.reduceMotion) 0.97f else 1f,
        animationSpec = GlassTokens.PressSpring,
        label = "loginCtaScale",
    )
    val bgColor = when {
        loading -> glacier.primary.copy(alpha = 0.84f)
        enabled -> glacier.primary
        glacier.isDark -> glacier.primary.copy(alpha = 0.28f)
        else -> glacier.primary.copy(alpha = 0.36f)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(bgColor)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        GlassSwapText(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White.copy(alpha = if (enabled || loading) 1f else 0.78f),
            maxLines = 1,
        )
    }
}
