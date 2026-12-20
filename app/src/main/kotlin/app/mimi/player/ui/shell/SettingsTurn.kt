package app.mimi.player.ui.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.mimi.player.R
import app.mimi.player.ui.press.PressButtonVariant
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.PressPaperGrain
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressTheme
import kotlinx.coroutines.launch

@Composable
internal fun SettingsTurn(
    settings: MimiSettings,
    screen: MimiScreenScope,
    motion: SettingsMotion,
    open: Boolean,
    modifier: Modifier = Modifier,
) {
    val ornaments = rememberCoroutineScope()
    LaunchedEffect(open, motion, screen.cover) {
        val fromRest = if (open) motion.position.value >= .99f else motion.position.value <= .01f
        if (fromRest) {
            ornaments.launch { motion.turnGear(open) }
            if (open) ornaments.launch { motion.enterGroups() }
        }
        motion.slide(open, screen.mode == LibraryMode.Classic, screen.cover)
    }
    val colors = PressTheme.colors
    val scrolled = remember { mutableStateOf(false) }
    val requestedOpen = rememberUpdatedState(open)
    val offscreen = remember(motion) { derivedStateOf { !requestedOpen.value && motion.position.value >= 1f } }
    val barShadow = animateFloatAsState(
        if (scrolled.value) 1f else 0f,
        tween(160, easing = PressFade),
        label = "settings header shadow",
    )
    val scope = remember(screen, motion) {
        MimiSettingsScope(
            screen,
            groupMotion = { index ->
                if (index !in 0..4) Modifier else Modifier.graphicsLayer {
                    val age = (motion.groupAge.value - 90f - index * 45f).coerceAtLeast(0f)
                    translationX = 26.dp.toPx() * cssSpringRemaining(age)
                    alpha = PressFade.transform((age / 240f).coerceAtMost(1f))
                    compositingStrategy = if (alpha > 0f && alpha < 1f) {
                        CompositingStrategy.Offscreen
                    } else CompositingStrategy.Auto
                }
            },
            onScrolled = { scrolled.value = it },
            offscreen = offscreen,
        )
    }

    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { translationX = size.width * motion.position.value.coerceIn(0f, 1f) },
    ) {
        Box(Modifier.matchParentSize().offset(x = (-44).dp)) {
            Box(
                Modifier.width(44.dp).fillMaxHeight()
                    .graphicsLayer { alpha = 1f - motion.position.value.coerceIn(0f, 1f) }
                    .background(Brush.horizontalGradient(
                        0f to Color.Transparent,
                        .6f to colors.ink.copy(alpha = .10f),
                        1f to colors.ink.copy(alpha = .34f),
                    )),
            )
        }
        Box(Modifier.fillMaxSize().background(colors.canvas)
            .then(if (screen.interactive) Modifier else InactiveSurface)) {
            PressPaperGrain(Modifier.matchParentSize())
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                        .height(64.dp)
                        .zIndex(1f)
                        .drawBehind {
                            if (barShadow.value > 0f) {
                                val stroke = .6.dp.toPx()
                                val y = size.height + stroke / 2f
                                drawLine(colors.hair, Offset(0f, y), Offset(size.width, y),
                                    strokeWidth = stroke, alpha = barShadow.value)
                            }
                        }
                        .padding(horizontal = PressTheme.spacing.chromeMargin),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PressRoundButton(
                        onClick = { screen.navigator.back() },
                        modifier = Modifier.testTag("mimi.settings.back"),
                        variant = PressButtonVariant.Paper,
                        contentDescription = "返回",
                        responseTraceTag = "mimi:settings-close:press",
                        icon = { color, size -> PressIcon(R.drawable.pr_ic_back, size, color = color) },
                    )
                    PressStyledText(
                        text = "设置",
                        modifier = Modifier.padding(start = PressTheme.spacing.s3).weight(1f),
                        style = PressTheme.typography.title.copy(color = colors.ink),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    settings.content(scope)
                }
            }
        }
    }
}
