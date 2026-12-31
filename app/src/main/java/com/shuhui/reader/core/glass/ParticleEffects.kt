package com.shuhui.reader.core.glass

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.layout
import com.shuhui.reader.core.haptics.LocalAccessibilityPrefs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 环境微光粒子背景（规格 1.5 反馈动效：环境粒子；仅在 Canvas 绘制，零布局重排，响应减弱动效）
 */
@Composable
fun AmbientLiquidBackdrop(
    isDark: Boolean,
    isPaused: Boolean = false,
    modifier: Modifier = Modifier
) {
    val a11y = LocalAccessibilityPrefs.current
    val appTheme = LocalAppTheme.current
    val particles = remember {
        val rng = Random(2026)
        List(22) {
            AmbientMote(
                baseX = rng.nextFloat(),
                baseY = rng.nextFloat(),
                radiusDp = 1.6f + rng.nextFloat() * 3.4f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                speed = 0.4f + rng.nextFloat() * 0.8f,
                alpha = 0.08f + rng.nextFloat() * 0.16f
            )
        }
    }

    val phase = if (a11y.reduceMotion || isPaused) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "ambientParticles")
        val p by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 18000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ambientPhase"
        )
        p
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        // 柔和底景氛围光晕（纯黑 OLED 保持 #000000 纯黑底色，同时保留微光光晕与悬浮微粒）
        val bgTop = if (appTheme.isDark == isDark) appTheme.bgTop else if (isDark) Color(0xFF0C111D) else Color(0xFFF3F5FA)
        val bgBottom = if (appTheme.isDark == isDark) appTheme.bgBottom else if (isDark) Color(0xFF11192B) else Color(0xFFEAEFF8)
        drawRect(brush = Brush.verticalGradient(listOf(bgTop, bgBottom)))

        val glow1 = if (appTheme.isDark == isDark) appTheme.glowPrimary else if (isDark) Color(0x283E72D6) else Color(0x227DA8F8)
        val glow2 = if (appTheme.isDark == isDark) appTheme.glowSecondary else if (isDark) Color(0x1EE5A158) else Color(0x20F2C085)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(glow1, Color.Transparent),
                center = Offset(size.width * 0.82f, size.height * 0.16f),
                radius = size.minDimension * 0.62f
            ),
            radius = size.minDimension * 0.62f,
            center = Offset(size.width * 0.82f, size.height * 0.16f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(glow2, Color.Transparent),
                center = Offset(size.width * 0.18f, size.height * 0.72f),
                radius = size.minDimension * 0.56f
            ),
            radius = size.minDimension * 0.56f,
            center = Offset(size.width * 0.18f, size.height * 0.72f)
        )

        val moteBaseColor = if (appTheme.isDark == isDark) appTheme.moteColor else if (isDark) Color(0xFFBFD8FF) else Color(0xFF5D7DB8)
        particles.forEach { m ->
            val dx = sin(phase * m.speed + m.phase) * 18f
            val dy = cos(phase * m.speed * 0.8f + m.phase) * 22f
            val cx = m.baseX * size.width + dx
            val cy = m.baseY * size.height + dy
            drawCircle(
                color = moteBaseColor.copy(alpha = m.alpha),
                radius = m.radiusDp * density,
                center = Offset(cx, cy)
            )
        }
    }
}

private data class AmbientMote(
    val baseX: Float,
    val baseY: Float,
    val radiusDp: Float,
    val phase: Float,
    val speed: Float,
    val alpha: Float
)

/**
 * BiliPai 同源思想删除书籍粒子消散组件 + 兄弟卡片微抖动管理器
 * 捕获当前卡片真实像素采样为 360 枚原色微粒，沿对角扫掠波前飘散消融，随后平滑收拢网格占位。
 */
object BookDissolveCoordinator {
    var activeDissolvingBookId by mutableStateOf<String?>(null)
}

@Composable
fun Modifier.jiggleWhenSiblingDissolving(bookId: String): Modifier {
    val a11y = LocalAccessibilityPrefs.current
    val dissolvingId = BookDissolveCoordinator.activeDissolvingBookId
    if (a11y.reduceMotion || dissolvingId == null || dissolvingId == bookId) return this

    val inf = rememberInfiniteTransition(label = "bookJiggle")
    val rot by inf.animateFloat(
        initialValue = -1.2f,
        targetValue = 1.2f,
        animationSpec = infiniteRepeatable(tween(78, easing = LinearEasing), RepeatMode.Reverse),
        label = "jiggleRot"
    )
    return this.graphicsLayer {
        rotationZ = rot
    }
}

private data class SampledDust(
    val startX: Float,
    val startY: Float,
    val vx: Float,
    val vy: Float,
    val delayFrac: Float,
    val radiusPx: Float,
    val color: Color
)

@Composable
fun ParticleDissolveBookBox(
    bookId: String,
    isDissolving: Boolean,
    onDissolveFinished: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val a11y = LocalAccessibilityPrefs.current
    val graphicsLayer = rememberGraphicsLayer()
    val progress = remember(bookId) { Animatable(0f) }
    val collapse = remember(bookId) { Animatable(1f) }
    var particles by remember(bookId) { mutableStateOf<List<SampledDust>>(emptyList()) }
    var hideOriginal by remember(bookId) { mutableStateOf(false) }
    val latestOnFinish by rememberUpdatedState(onDissolveFinished)

    LaunchedEffect(isDissolving, bookId) {
        if (!isDissolving) return@LaunchedEffect
        if (a11y.reduceMotion) {
            latestOnFinish()
            return@LaunchedEffect
        }
        BookDissolveCoordinator.activeDissolvingBookId = bookId
        val sampled = runCatching {
            val bmp = graphicsLayer.toImageBitmap().asAndroidBitmap()
                .copy(Bitmap.Config.ARGB_8888, false)
            val cols = 18
            val rows = 24
            val list = ArrayList<SampledDust>(cols * rows)
            val rng = Random(bookId.hashCode())
            val w = bmp.width.coerceAtLeast(1)
            val h = bmp.height.coerceAtLeast(1)
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val px = ((c + 0.5f) / cols * (w - 1)).roundToInt().coerceIn(0, w - 1)
                    val py = ((r + 0.5f) / rows * (h - 1)).roundToInt().coerceIn(0, h - 1)
                    val argb = bmp.getPixel(px, py)
                    val alpha = (argb ushr 24) and 0xFF
                    if (alpha > 24) {
                        val sweep = ((c.toFloat() / cols) * 0.55f + ((rows - r).toFloat() / rows) * 0.45f) * 0.48f
                        list.add(
                            SampledDust(
                                startX = (c + 0.5f) / cols,
                                startY = (r + 0.5f) / rows,
                                vx = (0.18f + rng.nextFloat() * 0.58f),
                                vy = -(0.28f + rng.nextFloat() * 0.72f),
                                delayFrac = sweep,
                                radiusPx = 2.4f + rng.nextFloat() * 2.6f,
                                color = Color(argb)
                            )
                        )
                    }
                }
            }
            bmp.recycle()
            list
        }.getOrDefault(emptyList())

        particles = sampled
        hideOriginal = true
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = 680, easing = LinearEasing))
        collapse.animateTo(0f, tween(durationMillis = 180))
        if (BookDissolveCoordinator.activeDissolvingBookId == bookId) {
            BookDissolveCoordinator.activeDissolvingBookId = null
        }
        latestOnFinish()
    }

    Box(
        modifier = modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val h = (placeable.height * collapse.value).roundToInt().coerceAtLeast(0)
            layout(placeable.width, h) {
                placeable.placeRelative(0, 0)
            }
        }
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer { alpha = if (hideOriginal) 0f else 1f }
                .drawWithContent {
                    if (size.width >= 2f && size.height >= 2f) {
                        graphicsLayer.record { this@drawWithContent.drawContent() }
                        drawLayer(graphicsLayer)
                    } else {
                        drawContent()
                    }
                }
        ) {
            content()
        }

        if (hideOriginal && particles.isNotEmpty()) {
            val t = progress.value
            Canvas(modifier = Modifier.matchParentSize()) {
                particles.forEach { p ->
                    val localT = ((t - p.delayFrac) / (1f - p.delayFrac).coerceAtLeast(0.15f)).coerceIn(0f, 1f)
                    val ease = localT * localT
                    val x = p.startX * size.width + p.vx * size.width * ease + sin(localT * 8f + p.startY * 10f) * 8f
                    val y = p.startY * size.height + p.vy * size.height * ease
                    val a = (1f - localT).coerceIn(0f, 1f)
                    if (a > 0.01f) {
                        drawCircle(
                            color = p.color.copy(alpha = a),
                            radius = p.radiusPx * (1f - localT * 0.45f),
                            center = Offset(x, y)
                        )
                    }
                }
            }
        }
    }
}
