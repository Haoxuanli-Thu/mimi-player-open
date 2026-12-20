package app.mimi.player.ui.hidden.unlock

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.mimi.player.core.MimiCore
import app.mimi.player.core.MimiCoreOwner
import app.mimi.player.core.PrivacyOptions
import app.mimi.player.core.Space
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressSwitch
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.pressSurface
import app.mimi.player.ui.queue.LocalSheetMotion
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.paperSheetItem
import app.mimi.player.ui.queue.rememberPaperSheetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val PinLength = 6

/** The authenticated entry point for the activity-owned Core. Success reports root pixel bounds. */
@Composable
fun HiddenUnlock(onUnlocked: (Rect) -> Unit, onDismiss: () -> Unit) {
    val owner = checkNotNull(LocalActivity.current as? MimiCoreOwner)
    HiddenUnlock(owner.mimiCore, onUnlocked, onDismiss)
}

/** Keep this mounted across the privacy scope change until the owner receives the success origin. */
@Composable
fun HiddenUnlock(core: MimiCore, onUnlocked: (Rect) -> Unit, onDismiss: () -> Unit) {
    HiddenUnlock(core, rememberPaperSheetState(), onUnlocked, onDismiss)
}

/** The shell can share this state with its backdrop modifier. */
@Composable
fun HiddenUnlock(
    core: MimiCore,
    sheetState: PaperSheetState,
    onUnlocked: (Rect) -> Unit,
    onDismiss: () -> Unit,
    prepared: PrivacyOptions? = null,
) {
    val sheet = sheetState
    val session = remember(core) { UnlockSession() }
    val scope = rememberCoroutineScope()
    val notifyUnlocked by rememberUpdatedState(onUnlocked)
    val notifyDismissed by rememberUpdatedState(onDismiss)
    val keyboard = LocalSoftwareKeyboardController.current
    var options by remember(core) { mutableStateOf<PrivacyOptions?>(null) }
    var fingerprintControl by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var submitControl by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var requestedFingerprint by remember { mutableStateOf(false) }
    var dismissedBeforeOptions by remember { mutableStateOf(false) }

    fun authenticate(origin: Rect, biometric: Boolean = false) {
        val config = options ?: return
        if (!sheet.isActive || session.busy || origin.isEmpty) return
        if (!biometric && !session.hasValidPin(config.configured)) return
        val pin = if (biometric) "" else session.pin
        val confirmation = if (biometric) "" else session.confirmation
        val enableBiometric = session.enableBiometric
        session.clearDigits()
        session.error = null
        session.busy = true
        keyboard?.hide()
        session.authentication = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                when {
                    biometric -> core.hidden.unlockBiometric()
                    config.configured -> core.hidden.unlockPin(pin, enableBiometric)
                    else -> core.hidden.setupPin(pin, confirmation, enableBiometric)
                }
                if (sheet.closing || !sheet.isActive) {
                    core.hidden.lock()
                    return@launch
                }
                session.authenticated = true
                val liveOrigin = (if (biometric) fingerprintControl else submitControl).rootBounds()
                notifyUnlocked(if (liveOrigin.isEmpty) origin else liveOrigin)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                session.error = if (biometric) null else pinError(failure.message)
            } finally {
                session.busy = session.authenticated
            }
        }
    }

    DisposableEffect(session) {
        onDispose {
            session.authentication?.cancel()
            session.clearDigits()
        }
    }
    BackHandler(enabled = options == null && !dismissedBeforeOptions) {
        dismissedBeforeOptions = true
        session.clearDigits()
        scope.launch {
            cancelChallenge(core)
            notifyDismissed()
        }
    }
    LaunchedEffect(core, sheet) {
        val config = try {
            prepared ?: core.hidden.prepare()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (!dismissedBeforeOptions) notifyDismissed()
            return@LaunchedEffect
        }
        if (dismissedBeforeOptions) return@LaunchedEffect
        options = config
        val title = when {
            !config.configured -> "设置隐藏空间密码"
            config.purpose == "import" -> "验证密码后导入"
            config.purpose == "export" -> "验证密码后导出"
            else -> "解锁隐藏空间"
        }
        sheet.show(title) {
            UnlockForm(
                config, session,
                onSubmit = { authenticate(submitControl.rootBounds()) },
                onBiometric = { authenticate(fingerprintControl.rootBounds(), biometric = true) },
                onSubmitPositioned = { submitControl = it },
                onBiometricPositioned = { fingerprintControl = it },
            )
        }
        snapshotFlow { sheet.closing || !sheet.isActive }.first { it }
        session.clearDigits()
        if (!session.authenticated) {
            session.authentication?.cancel()
            cancelChallenge(core)
            snapshotFlow { !sheet.isActive }.first { it }
            notifyDismissed()
        }
    }
    LaunchedEffect(options, fingerprintControl) {
        if (prepared == null && options?.biometricEnabled == true && fingerprintControl != null && !requestedFingerprint) {
            snapshotFlow { sheet.isActive && sheet.position <= 0f }.first { it }
            val origin = fingerprintControl.rootBounds()
            if (!origin.isEmpty) {
                requestedFingerprint = true
                authenticate(origin, biometric = true)
            }
        }
    }
    PaperSheetHost(sheet)
}

private suspend fun cancelChallenge(core: MimiCore) {
    try {
        core.hidden.cancel()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The native route can still close if Core already invalidated the challenge.
    }
}

private fun LayoutCoordinates?.rootBounds(): Rect =
    if (this != null && isAttached) boundsInRoot() else Rect.Zero

private class UnlockSession {
    var pin by mutableStateOf("")
    var confirmation by mutableStateOf("")
    var enableBiometric by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var authenticated = false
    var authentication: Job? = null

    fun clearDigits() {
        pin = ""
        confirmation = ""
    }

    fun hasValidPin(configured: Boolean): Boolean {
        error = when {
            pin.length != PinLength -> "请输入 6 位数字密码"
            !configured && confirmation != pin -> {
                clearDigits()
                "两次输入的密码不一致"
            }
            else -> null
        }
        return error == null
    }
}

private fun pinError(message: String?, fallback: String = "无法解锁隐藏空间"): String = when {
    message == null -> fallback
    message in CredentialErrors || RetryMessage.matches(message) -> message
    else -> fallback
}

private val CredentialErrors = setOf(
    "密码错误次数过多，请在 30 秒后重试", "密码不正确", "请输入 6 位数字密码",
    "两次输入的密码不一致", "请先验证原密码", "请先设置密码",
    "指纹未启用", "密码验证失败，请重试",
)
private val RetryMessage = Regex("请在 [0-9]+ 秒后重试")

@Composable
internal fun EnableFingerprintSheet(core: MimiCore, onEnabled: () -> Unit) {
    val session = remember(core) { UnlockSession() }
    val sheet = LocalSheetMotion.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val privacy = remember(core) { core.hidden.privacy.value }
    fun submit() {
        if (session.busy || sheet?.closing == true || !session.hasValidPin(configured = true)) return
        val pin = session.pin
        session.clearDigits()
        session.busy = true
        keyboard?.hide()
        session.authentication = scope.launch {
            try {
                if (privacy.space != Space.HIDDEN || core.hidden.privacy.value != privacy) return@launch
                core.hidden.enableBiometric(pin)
                if (core.hidden.privacy.value == privacy && sheet?.closing != true) onEnabled()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                session.error = pinError(failure.message, "无法启用指纹快捷解锁")
            } finally {
                session.busy = false
            }
        }
    }
    LaunchedEffect(sheet, session) {
        if (sheet != null) {
            snapshotFlow { sheet.closing }.first { it }
            session.clearDigits()
            session.authentication?.cancel()
        }
    }
    DisposableEffect(session) {
        onDispose { session.clearDigits() }
    }
    val form = Modifier.fillMaxWidth().layout { child, bounds ->
        val content = child.measure(bounds)
        val height = ((content.height / density).roundToInt() * density).roundToInt()
            .coerceIn(bounds.minHeight, bounds.maxHeight)
        layout(content.width, height) { content.place(0, height - content.height) }
    }
    Column(form, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PinField("6 位数字密码", session.pin, { session.pin = it }, !session.busy,
            "mimi.fingerprint.pin", ImeAction.Done, ::submit, Modifier.paperSheetItem(0), snapCells = true)
        session.error?.let { PressStyledText(it, PressTheme.typography.meta) }
        PressPill("验证密码", ::submit,
            Modifier.fillMaxWidth().paperSheetItem(1).padding(top = 32.dp, bottom = 4.dp),
            ink = true, inputEnabled = !session.busy)
    }
}

@Composable
fun HiddenChangePinSheet(core: MimiCore, onChanged: () -> Unit) {
    val session = remember(core) { UnlockSession() }
    var previous by remember(core) { mutableStateOf("") }
    val sheet = LocalSheetMotion.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val notifyChanged by rememberUpdatedState(onChanged)
    val spacing = PressTheme.spacing
    val labelHeight = PressTheme.typography.meta.lineHeight
    val enabled = !session.busy
    val leadingField = Modifier.layout { measurable, constraints ->
        val field = measurable.measure(constraints)
        val cellGap = spacing.s2.toPx()
        val cellHeight = (field.width - cellGap * (PinLength - 1)) / PinLength
        val cssHeight = spacing.s3.toPx() + labelHeight.toPx() + cellGap + cellHeight + spacing.s4.toPx()
        // The legacy grid rounds the three fractional field heights as a stack.
        val rounding = ((cssHeight - field.height) * 3f).roundToInt().coerceIn(-3, 3)
        val height = (field.height + rounding).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(field.width, height) { field.place(0, 0) }
    }

    fun submit() {
        if (session.busy) return
        if (previous.length != PinLength) {
            previous = ""
            session.clearDigits()
            session.error = "请输入 6 位数字密码"
            return
        }
        if (!session.hasValidPin(configured = false)) {
            previous = ""
            session.clearDigits()
            return
        }
        val old = previous
        val updated = session.pin
        val confirmation = session.confirmation
        previous = ""
        session.clearDigits()
        session.busy = true
        keyboard?.hide()
        scope.launch {
            try {
                core.hidden.changePin(old, updated, confirmation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                session.error = pinError(failure.message, fallback = "无法修改密码")
                return@launch
            } finally {
                session.busy = false
            }
            notifyChanged()
        }
    }

    LaunchedEffect(sheet, session) {
        if (sheet != null) {
            snapshotFlow { sheet.closing }.first { it }
            previous = ""
            session.clearDigits()
        }
    }
    DisposableEffect(session) {
        onDispose {
            previous = ""
            session.clearDigits()
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PinField("原密码", previous, { previous = it }, enabled, "mimi.change-pin.previous", ImeAction.Next,
            { focus.moveFocus(FocusDirection.Next) }, leadingField.paperSheetItem(0))
        PinField("新密码（6 位数字）", session.pin, { session.pin = it }, enabled, "mimi.change-pin.new", ImeAction.Next,
            { focus.moveFocus(FocusDirection.Next) }, Modifier.paperSheetItem(1))
        PinField("再次输入密码", session.confirmation, { session.confirmation = it }, enabled, "mimi.change-pin.confirm",
            ImeAction.Done, ::submit, Modifier.paperSheetItem(2))
        session.error?.let { PressStyledText(it, PressTheme.typography.meta) }
        PressPill(
            "保存密码", ::submit,
            Modifier.fillMaxWidth().paperSheetItem(3)
                .padding(top = spacing.s2 + spacing.s6, bottom = spacing.s1).testTag("mimi.change-pin.submit"),
            ink = true, inputEnabled = enabled,
        )
    }
}

@Composable
private fun UnlockForm(
    config: PrivacyOptions,
    session: UnlockSession,
    onSubmit: () -> Unit,
    onBiometric: () -> Unit,
    onSubmitPositioned: (LayoutCoordinates) -> Unit,
    onBiometricPositioned: (LayoutCoordinates) -> Unit,
) {
    val focus = LocalFocusManager.current
    val spacing = PressTheme.spacing
    val enabled = !session.busy
    val showFingerprint = config.configured && config.biometricEnabled
    val offerFingerprint = config.purpose == "open" && config.biometricAvailable && !config.biometricEnabled
    var order = 0
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PinField(
            "6 位数字密码",
            session.pin, { session.pin = it }, enabled, "mimi.unlock.pin",
            if (config.configured) ImeAction.Done else ImeAction.Next,
            onDone = { if (config.configured) onSubmit() else focus.moveFocus(FocusDirection.Next) },
            modifier = Modifier.paperSheetItem(order++),
        )
        if (!config.configured) {
            PinField("再次输入密码", session.confirmation, { session.confirmation = it }, enabled,
                "mimi.unlock.confirm", ImeAction.Done, onSubmit, Modifier.paperSheetItem(order++))
        }
        if (offerFingerprint) {
            Row(
                Modifier.fillMaxWidth()
                    .paperSheetItem(order++)
                    .padding(bottom = spacing.s2)
                    .toggleable(session.enableBiometric, enabled = enabled, role = Role.Switch) { session.enableBiometric = it }
                    .padding(vertical = spacing.s2),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PressStyledText("同时启用指纹解锁", PressTheme.typography.body)
                PressSwitch(session.enableBiometric)
            }
        }
        session.error?.let { PressStyledText(it, PressTheme.typography.meta) }
        Column(
            Modifier.fillMaxWidth().paperSheetItem(order)
                .padding(top = spacing.s2 + spacing.s6, bottom = spacing.s1),
            verticalArrangement = Arrangement.spacedBy(spacing.s3),
        ) {
            PressPill(
                when {
                    !config.configured -> "保存密码"
                    config.purpose == "export" -> "验证并导出"
                    else -> "解锁"
                }, onSubmit,
                Modifier.fillMaxWidth().testTag("mimi.unlock.submit").onGloballyPositioned(onSubmitPositioned),
                ink = true, inputEnabled = enabled,
            )
            if (showFingerprint) {
                PressPill(
                    "使用指纹", onBiometric,
                    Modifier.fillMaxWidth().testTag("mimi.unlock.biometric").onGloballyPositioned(onBiometricPositioned),
                    inputEnabled = enabled,
                )
            }
        }
    }
}

@Composable
private fun PinField(
    label: String,
    digits: String,
    onDigits: (String) -> Unit,
    enabled: Boolean,
    tag: String,
    imeAction: ImeAction,
    onDone: () -> Unit,
    modifier: Modifier,
    snapCells: Boolean = false,
) {
    val colors = PressTheme.colors
    val spacing = PressTheme.spacing
    val type = PressTheme.typography
    val radius = PressTheme.radii.small
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().padding(top = spacing.s3, bottom = spacing.s4),
        verticalArrangement = Arrangement.spacedBy(spacing.s2),
    ) {
        PressStyledText(label, type.meta.copy(color = colors.sec))
        Box(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.s2)) {
                repeat(PinLength) { index ->
                    val filled by animateFloatAsState(
                        if (index < digits.length) 1f else 0f, PressSpring.spec(0.001f), label = "PIN cell",
                    )
                    val active = focused && index == digits.length.coerceAtMost(PinLength - 1)
                    val outline by animateFloatAsState(
                        if (active) 1f else 0f,
                        tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing),
                        label = "PIN focus ring",
                    )
                    // The enrollment grid paints each border at a whole CSS pixel before scaling.
                    val grid = if (!snapCells) Modifier else Modifier.layout { child, bounds ->
                        val edge = bounds.maxWidth
                        val left = index * (edge + spacing.s2.roundToPx())
                        fun snap(px: Int) = ((px / density).roundToInt() * density).roundToInt()
                        val x = snap(left)
                        val height = snap(edge)
                        val cell = child.measure(androidx.compose.ui.unit.Constraints.fixed(snap(left + edge) - x, height))
                        layout(edge, edge) { cell.place(x - left, edge - height) }
                    }
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).then(grid).pressSurface(PressSurface.ChipPressed, radius)
                            .drawBehind {
                                val amount = outline.coerceAtLeast(0f)
                                if (amount > 0f) {
                                    val stroke = 1.5.dp.toPx() * amount
                                    val half = stroke / 2f
                                    drawRoundRect(
                                        colors.ink.copy(alpha = amount.coerceAtMost(1f)),
                                        topLeft = Offset(-half, -half),
                                        size = Size(size.width + stroke, size.height + stroke),
                                        cornerRadius = CornerRadius(radius.toPx() + half),
                                        style = Stroke(stroke),
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(spacing.s3).graphicsLayer { scaleX = filled; scaleY = filled }
                            .background(colors.ink, CircleShape))
                    }
                }
            }
            BasicTextField(
                value = digits,
                textStyle = type.body,
                onValueChange = { value -> onDigits(value.filter { it in '0'..'9' }.take(PinLength)) },
                modifier = Modifier.matchParentSize().alpha(0f).onFocusChanged { focused = it.isFocused }
                    .testTag(tag).semantics { contentDescription = label },
                enabled = enabled,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = imeAction),
                keyboardActions = KeyboardActions(onDone = { onDone() }, onNext = { onDone() }),
            )
        }
    }
}
