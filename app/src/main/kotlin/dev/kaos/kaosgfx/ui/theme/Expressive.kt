package dev.kaos.kaosgfx.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * "Material 3 Expressive" look for KaosGFX PowerVR, built on stable Compose APIs:
 * springy motion, big rounded shapes, bold type, a floating pill navigation bar,
 * wavy progress and a morphing loader.
 */
object ExpressiveMotion {
    /** Bouncy spring for movement and size (the "expressive" feel). */
    fun <T> spatial(): SpringSpec<T> = spring(dampingRatio = 0.6f, stiffness = 380f)

    /** Slightly snappier bounce for small things such as press feedback. */
    fun <T> snappy(): SpringSpec<T> = spring(dampingRatio = 0.45f, stiffness = 520f)

    /** No-overshoot spring for colour and alpha. */
    fun <T> effects(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 1400f)
}

/** Scales the content down while a finger is on it and bounces back on release. */
fun Modifier.expressivePress(pressedScale: Float = 0.95f): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = ExpressiveMotion.snappy(),
        label = "pressScale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                pressed = true
                waitForUpOrCancellation()
                pressed = false
            }
        }
}

/** Items spring up and fade in, staggered by [index]. Plays once per item. */
fun Modifier.expressiveEntrance(index: Int = 0): Modifier = composed {
    var played by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!played) {
            delay(index.coerceIn(0, 8) * 45L)
            progress.animateTo(1f, ExpressiveMotion.spatial())
            played = true
        }
    }
    this.graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * 40.dp.toPx()
        val s = 0.92f + 0.08f * p
        scaleX = s
        scaleY = s
    }
}

/** Wavy determinate progress bar (the wave scrolls while the bar fills). */
@Composable
fun WavyProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = PrimaryNeon,
    trackColor: Color = SurfaceVariantDark
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "wavePhase"
    )
    val fill by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = ExpressiveMotion.spatial(),
        label = "waveFill"
    )
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
    ) {
        val stroke = 7.dp.toPx()
        val amplitude = 5.dp.toPx()
        val wavelength = 30.dp.toPx()
        val step = 3.dp.toPx()
        val midY = size.height / 2f
        val endX = (size.width * fill.coerceIn(0f, 1f)).coerceAtLeast(stroke)

        if (endX < size.width) {
            drawLine(
                color = trackColor,
                start = Offset(endX, midY),
                end = Offset(size.width - stroke / 2f, midY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }

        val path = Path()
        var x = stroke / 2f
        path.moveTo(x, midY + amplitude * sin(x / wavelength * 2f * PI.toFloat() + phase))
        while (x < endX) {
            x += step
            val px = if (x > endX) endX else x
            path.lineTo(px, midY + amplitude * sin(px / wavelength * 2f * PI.toFloat() + phase))
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/** Spinning shape that morphs between a squircle and a circle. Replaces the circular spinner. */
@Composable
fun ExpressiveLoader(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = PrimaryNeon
) {
    val transition = rememberInfiniteTransition(label = "loader")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
        label = "loaderRotation"
    )
    val corner by transition.animateFloat(
        initialValue = 24f,
        targetValue = 50f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "loaderCorner"
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotation }
            .background(color, RoundedCornerShape(corner.toInt().coerceIn(0, 50)))
    )
}

data class ExpressiveNavItem(val label: String, val icon: ImageVector)

/** Floating pill navigation bar: the selected item grows to show its label with a springy bounce. */
@Composable
fun ExpressiveNavBar(
    items: List<ExpressiveNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        shape = CircleShape,
        color = SurfaceVariantDark,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp
    ) {
        Row(
            modifier = Modifier
                .padding(6.dp)
                .animateContentSize(ExpressiveMotion.spatial()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val bg by animateColorAsState(
                    targetValue = if (selected) PrimaryNeon else Color.Transparent,
                    animationSpec = ExpressiveMotion.effects(),
                    label = "navBg"
                )
                val tint by animateColorAsState(
                    targetValue = if (selected) Color.Black else TextSecondary,
                    animationSpec = ExpressiveMotion.effects(),
                    label = "navTint"
                )
                Row(
                    modifier = Modifier
                        .expressivePress(0.92f)
                        .clip(CircleShape)
                        .background(bg)
                        .clickable(role = Role.Tab, onClick = { onSelect(index) })
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .animateContentSize(ExpressiveMotion.spatial()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = item.label,
                        tint = tint
                    )
                    AnimatedVisibility(
                        visible = selected,
                        enter = fadeIn(ExpressiveMotion.effects()) + expandHorizontally(ExpressiveMotion.spatial()),
                        exit = fadeOut(ExpressiveMotion.effects()) + shrinkHorizontally(ExpressiveMotion.spatial())
                    ) {
                        Text(
                            text = item.label,
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }
        }
    }
}
