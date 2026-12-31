package com.shuhui.reader.core.glass

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material3.Icon
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceAtMost
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.haptics.LiquidDockHapticPolicy
import com.shuhui.reader.core.haptics.LocalAccessibilityPrefs
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.APP_DAY_THEMES
import com.shuhui.reader.core.model.AppThemePreset
import com.shuhui.reader.core.model.HapticKind
import com.shuhui.reader.core.model.MainTab
import com.shuhui.reader.core.model.ToastLevel
import com.shuhui.reader.core.model.ToastMessage
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.BackdropEffectScope
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 严格无环双层采样上下文（杜绝任何 RenderNode 自循环录制崩溃）：
 * - LocalInnerBackdrop：仅录制底层纯 Canvas 背景粒子层（供页面内部卡片/操作岛无环采样）
 * - LocalChromeBackdrop：录制完整主页面内容层（仅供位于其子树外部的悬浮底部液滴导航、抽屉弹层、提示条采样）
 */
val LocalInnerBackdrop = staticCompositionLocalOf<Backdrop?> { null }
val LocalChromeBackdrop = staticCompositionLocalOf<Backdrop?> { null }
val LocalIsDarkGlass = staticCompositionLocalOf { false }
val LocalAppTheme = staticCompositionLocalOf { APP_DAY_THEMES.first() }

/**
 * 真我 GT7 Pro (Android 15/16) 实机验证原生硬件高斯模糊 + 鲜艳度提亮缓存管线
 */
internal object NativeGlassBlurCache {
    private data class Key(val radiusTenths: Int, val satHundredths: Int)
    private val cache = LruCache<Key, RenderEffect>(24)

    @Synchronized
    fun effect(radiusPx: Float, saturation: Float = 1.38f): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val r = if (radiusPx.isFinite()) radiusPx.coerceAtLeast(0f) else 0f
        val key = Key((r * 10f).roundToInt(), (saturation * 100f).roundToInt())
        cache.get(key)?.let { return it }
        val color = RenderEffect.createColorFilterEffect(
            ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) })
        )
        val out = if (r > 0.5f) {
            RenderEffect.createBlurEffect(r, r, color, Shader.TileMode.CLAMP)
        } else {
            color
        }
        cache.put(key, out)
        return out
    }

    fun padding(radiusPx: Float, currentPadding: Float): Float =
        max(currentPadding, ceil(radiusPx.coerceAtLeast(0f) * 2.5f))
}

/**
 * 真我 GT7 Pro / Adreno 830 实机验证 AGSL 液态玻璃边缘透镜折射与色散 Shader
 */
internal fun BackdropEffectScope.shuhuiLiquidLens(
    refractionHeight: Float,
    refractionAmount: Float,
    depthEffect: Boolean = false,
    chromaticAberration: Float = 0f
) {
    if (!isRuntimeShaderSupported() || refractionHeight <= 0.5f || refractionAmount <= 0.5f) return
    if (size.width <= 2f || size.height <= 2f) return
    if (padding < refractionAmount) padding = refractionAmount
    val cornerShape = shape as? CornerBasedShape ?: return
    val maxRadius = size.minDimension / 2f
    val isLtr = layoutDirection == LayoutDirection.Ltr
    val radii = floatArrayOf(
        (if (isLtr) cornerShape.topStart else cornerShape.topEnd).toPx(size, this),
        (if (isLtr) cornerShape.topEnd else cornerShape.topStart).toPx(size, this),
        (if (isLtr) cornerShape.bottomEnd else cornerShape.bottomStart).toPx(size, this),
        (if (isLtr) cornerShape.bottomStart else cornerShape.bottomEnd).toPx(size, this),
    )
    val sf = downscaleFactor.coerceAtLeast(1).toFloat()
    val dispersion = chromaticAberration > 0.01f
    runtimeShaderEffect(
        key = if (dispersion) "ShuHuiLiquidLensDispersion" else "ShuHuiLiquidLens",
        shaderString = if (dispersion) SHUHUI_DISPERSION_SHADER else SHUHUI_LENS_SHADER,
        uniformShaderName = "content"
    ) {
        setFloatUniform("size", size.width / sf, size.height / sf)
        setFloatUniform("offset", -padding / sf, -padding / sf)
        setFloatUniform("cornerRadii", FloatArray(4) { radii[it].fastCoerceAtMost(maxRadius) / sf })
        setFloatUniform("refractionHeight", refractionHeight / sf)
        setFloatUniform("refractionAmount", -refractionAmount / sf)
        setFloatUniform("depthEffect", if (depthEffect) 1f else 0f)
        if (dispersion) setFloatUniform("chromaticAberration", chromaticAberration)
    }
}

private const val SDF_COMMON = """
float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) { if (coord.y <= 0.0) return radii.y; else return radii.z; }
    else { if (coord.y <= 0.0) return radii.x; else return radii.w; }
}
float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}
float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) return sign(coord) * normalize(max(cornerCoord, 0.0) + float2(0.0001));
    float gradX = step(cornerCoord.y, cornerCoord.x);
    return sign(coord) * float2(gradX, 1.0 - gradX);
}
float circleMap(float x) { return 1.0 - sqrt(max(0.0, 1.0 - x * x)); }
"""

private const val SHUHUI_LENS_SHADER = """
uniform shader content;
uniform float2 size; uniform float2 offset; uniform float4 cornerRadii;
uniform float refractionHeight; uniform float refractionAmount; uniform float depthEffect;
$SDF_COMMON
half4 main(float2 coord) {
    float2 halfSize = max(size * 0.5, float2(1.0)); float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(coord, cornerRadii); float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) return content.eval(coord); sd = min(sd, 0.0);
    float d = circleMap(clamp(1.0 - -sd / max(refractionHeight, 0.001), 0.0, 1.0)) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 safeCenter = centeredCoord / max(length(centeredCoord), 0.001);
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * safeCenter + float2(0.0001));
    return content.eval(coord + d * grad);
}
"""

private const val SHUHUI_DISPERSION_SHADER = """
uniform shader content;
uniform float2 size; uniform float2 offset; uniform float4 cornerRadii;
uniform float refractionHeight; uniform float refractionAmount; uniform float depthEffect;
uniform float chromaticAberration;
$SDF_COMMON
half4 main(float2 coord) {
    float2 halfSize = max(size * 0.5, float2(1.0)); float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(coord, cornerRadii); float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) return content.eval(coord); sd = min(sd, 0.0);
    float d = circleMap(clamp(1.0 - -sd / max(refractionHeight, 0.001), 0.0, 1.0)) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 safeCenter = centeredCoord / max(length(centeredCoord), 0.001);
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * safeCenter + float2(0.0001));
    float2 refractedCoord = coord + d * grad;
    float dispersionIntensity = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / max(halfSize.x * halfSize.y, 1.0));
    float2 dispersedCoord = d * grad * dispersionIntensity; half4 color = half4(0.0);
    half4 red = content.eval(refractedCoord + dispersedCoord); color.r += red.r/3.5; color.a += red.a/7.0;
    half4 orange = content.eval(refractedCoord + dispersedCoord*0.6666667); color.r += orange.r/3.5; color.g += orange.g/7.0; color.a += orange.a/7.0;
    half4 yellow = content.eval(refractedCoord + dispersedCoord*0.3333333); color.r += yellow.r/3.5; color.g += yellow.g/3.5; color.a += yellow.a/7.0;
    half4 green = content.eval(refractedCoord); color.g += green.g/3.5; color.a += green.a/7.0;
    half4 cyan = content.eval(refractedCoord - dispersedCoord*0.3333333); color.g += cyan.g/3.5; color.b += cyan.b/3.0; color.a += cyan.a/7.0;
    half4 blue = content.eval(refractedCoord - dispersedCoord*0.6666667); color.b += blue.b/3.0; color.a += blue.a/7.0;
    half4 purple = content.eval(refractedCoord - dispersedCoord); color.r += purple.r/7.0; color.b += purple.b/3.0; color.a += purple.a/7.0;
    return color;
}
"""

@Stable
private class ShuHuiCombinedBackdrop(
    private val first: Backdrop,
    private val second: Backdrop
) : Backdrop {
    override val isCoordinatesDependent: Boolean =
        first.isCoordinatesDependent || second.isCoordinatesDependent
    override val offsetResidualX: Float get() = first.offsetResidualX
    override val offsetResidualY: Float get() = first.offsetResidualY

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Int
    ) {
        with(first) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
        with(second) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
    }
}

/** BiliPai 同源液态玻璃阻尼弹簧参数 */
object BiliPaiGlassSprings {
    private fun stiffnessFromResponse(response: Float): Float {
        val v = 2.0 * PI / response
        return (v * v).toFloat()
    }

    fun <T> expand() = spring<T>(
        dampingRatio = 0.76f,
        stiffness = stiffnessFromResponse(0.38f)
    )

    fun <T> settle() = spring<T>(
        dampingRatio = 0.74f,
        stiffness = stiffnessFromResponse(0.35f)
    )

    fun <T> crisp() = spring<T>(
        dampingRatio = 0.80f,
        stiffness = stiffnessFromResponse(0.28f)
    )
}

/**
 * 通用无环液态玻璃功能层容器：
 * 默认只采样 LocalInnerBackdrop（底层纯背景粒子层），绝不发生自循环采样！
 * 悬浮在外部的顶/底导航、抽屉、阅读菜单可显式传入外部 backdrop 采样真实滚动内容。
 */
@Composable
fun Modifier.liquidGlassSurface(
    backdrop: Backdrop? = LocalInnerBackdrop.current,
    isDark: Boolean = LocalIsDarkGlass.current,
    shape: Shape = RoundedRectangle(22.dp),
    blurDp: Dp = 18.dp,
    refractHeightDp: Dp = 11.dp,
    refractAmountDp: Dp = 14.dp,
    pressBoost: Float = 0f,
    enableDispersionInDark: Boolean = true,
    surfaceAlphaOverride: Float? = null,
    fastCardMode: Boolean = false
): Modifier {
    val a11y = LocalAccessibilityPrefs.current
    val density = LocalDensity.current
    val appTheme = LocalAppTheme.current

    val baseAlpha = surfaceAlphaOverride ?: when {
        a11y.reduceTransparency -> if (isDark) 0.94f else 0.95f
        appTheme.isDark == isDark -> appTheme.glassAlpha
        isDark -> 0.56f
        else -> 0.64f
    }
    val baseGlassColor = if (appTheme.isDark == isDark) {
        appTheme.glassBody
    } else if (isDark) {
        Color(0xFF12192B)
    } else {
        Color(0xFFFFFFFF)
    }
    val bodyColor = baseGlassColor.copy(alpha = (baseAlpha + pressBoost * 0.08f).coerceIn(0f, 0.98f))

    val blurPx = with(density) { (if (a11y.reduceTransparency) 0.dp else blurDp).toPx() }
    val rHeightPx = with(density) { refractHeightDp.toPx() }
    val rAmountPx = with(density) { refractAmountDp.toPx() }
    val composeBlurEffect = remember(blurPx) {
        NativeGlassBlurCache.effect(blurPx)?.asComposeRenderEffect()
    }

    val glassMod = if (!fastCardMode && backdrop != null && !a11y.reduceTransparency && composeBlurEffect != null) {
        this.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                renderEffect = composeBlurEffect
                downscaleFactor = 2
                padding = NativeGlassBlurCache.padding(blurPx, padding)
                shuhuiLiquidLens(
                    refractionHeight = rHeightPx,
                    refractionAmount = rAmountPx,
                    depthEffect = true,
                    chromaticAberration = if (isDark && enableDispersionInDark) 0.36f else 0f
                )
            },
            onDrawSurface = {
                drawRect(bodyColor)
                // 顶部镜面高光带
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(
                            alpha = when {
                                appTheme.isPureOled && isDark -> 0.08f + pressBoost * 0.08f
                                isDark -> 0.16f + pressBoost * 0.12f
                                else -> 0.52f + pressBoost * 0.18f
                            }
                        ),
                        0.38f to Color.Transparent
                    )
                )
                // 底部冷色回光（仅夜间呈现，纯黑 OLED 保持极低亮度以免点亮像素）
                if (isDark && !(appTheme.isPureOled && appTheme.isDark)) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.65f to Color.Transparent,
                            1f to appTheme.accent.copy(alpha = 0.10f + pressBoost * 0.06f)
                        )
                    )
                }
            }
        )
    } else {
        // 轻量列表卡片玻璃模式：零离屏模糊开销，保留通透体色 + 顶部镜面高光带，滚动帧率满血 120Hz
        this
            .clip(shape)
            .background(bodyColor, shape)
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(
                            alpha = when {
                                appTheme.isPureOled && isDark -> 0.06f
                                isDark -> 0.11f
                                else -> 0.42f
                            }
                        ),
                        0.42f to Color.Transparent
                    )
                )
            }
    }

    // 外缘描边：日间严格中性细环（绝不出现青蓝色细线！）；夜间极细色散描边环（顶偏白、右上冷蓝、左下暖橙）
    val rimBrush = if (isDark) {
        Brush.sweepGradient(
            0.00f to Color(0x9973B6FF),
            0.22f to Color(0x443B5998),
            0.42f to Color(0x77FFAA64),
            0.62f to Color(0x55FFFFFF),
            0.78f to Color(0xCCFFFFFF),
            0.92f to Color(0xAA6EB5FF),
            1.00f to Color(0x9973B6FF)
        )
    } else {
        Brush.verticalGradient(
            0.0f to Color(0xCCFFFFFF),
            0.45f to Color(0x181A1F2B),
            1.0f to Color(0x241A1F2B)
        )
    }
    val strokeWidth = if (a11y.highContrast) 1.3.dp else 0.75.dp
    return glassMod.border(strokeWidth, rimBrush, shape)
}

/**
 * 规格 1.3 像素级复刻：底部液滴透镜纯图标胶囊导航（真我 GT7 Pro 实机验证双层 CombinedBackdrop 折射架构）
 * - 居中胶囊 210×58dp，三格等分（书架 / 找书 / 统计），纯图标不含文字
 * - 四层光学阴影（接触影 / 近距影 / 环境影 / 长距冷影）
 * - 日间中性细环（绝无青蓝边线）+ 真实背景模糊折射；夜间深色色散描边 + 透镜蓝色焦散
 * - 1:1 跟手拖拽 + 速度横向拉伸与剪切形变 + 松手阻尼回弹吸附 + 跨槽迟滞防抖触觉
 */
@Composable
fun LiquidDropletBottomNav(
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    visible: Boolean,
    backdrop: Backdrop?,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val a11y = LocalAccessibilityPrefs.current
    val haptics = LocalHapticEngine.current
    val density = LocalDensity.current
    val appTheme = LocalAppTheme.current
    val scope = rememberCoroutineScope()
    val touchSlopPx = LocalViewConfiguration.current.touchSlop

    val dockWidth = 280.dp
    val dockHeight = 64.dp
    val innerPad = 4.dp
    val slotCount = 3
    val slotWidth = (dockWidth - innerPad * 2) / slotCount
    val slotWidthPx = with(density) { slotWidth.toPx() }
    val innerPadPx = with(density) { innerPad.toPx() }
    val capsuleShape = remember { Capsule() }

    val lensPos = remember { Animatable(selectedTab.index.toFloat()) }
    val pressAnim = remember { Animatable(0f) }
    val dockRubberX = remember { Animatable(0f) }
    var dragVelocitySlotsPerSec by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    val latestSelected by rememberUpdatedState(selectedTab)
    val latestOnSelect by rememberUpdatedState(onSelectTab)
    val hapticPolicy = remember { LiquidDockHapticPolicy() }

    LaunchedEffect(selectedTab) {
        if (!isDragging && abs(lensPos.targetValue - selectedTab.index.toFloat()) > 0.001f) {
            lensPos.animateTo(
                targetValue = selectedTab.index.toFloat(),
                animationSpec = BiliPaiGlassSprings.settle()
            )
        }
    }

    val hideProgress by animateFloatAsState(
        targetValue = if (visible) 0f else 1f,
        animationSpec = if (a11y.reduceMotion) tween(0) else BiliPaiGlassSprings.crisp(),
        label = "navHideProgress"
    )

    // 真实绑定挂载的激活态图标采样层（与 LiquidTab 在真我 GT7 Pro 上的双层无环折射管线一致）
    val activeTabsBackdrop = rememberLayerBackdrop()
    val dropletBackdrop: Backdrop? = remember(backdrop, activeTabsBackdrop) {
        if (backdrop != null) ShuHuiCombinedBackdrop(backdrop, activeTabsBackdrop) else null
    }
    val dockBlurPx = with(density) { 14.dp.toPx() }
    val dockBlurEffect = remember(dockBlurPx) {
        NativeGlassBlurCache.effect(dockBlurPx)?.asComposeRenderEffect()
    }

    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 16.dp)
            .graphicsLayer {
                alpha = (1f - hideProgress).coerceIn(0f, 1f)
                translationY = hideProgress * 92.dp.toPx() + (-pressAnim.value * 1.4.dp.toPx())
                val rubberFrac = (dockRubberX.value / size.width.coerceAtLeast(1f)).coerceIn(-1f, 1f)
                translationX = 8.dp.toPx() * rubberFrac.sign * (1f - (1f - abs(rubberFrac)) * (1f - abs(rubberFrac)))
                val dockPressScale = 1f + pressAnim.value * 0.025f
                scaleX = dockPressScale
                scaleY = dockPressScale
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(dockWidth, dockHeight)
                .pointerInput(visible, slotWidthPx) {
                    if (!visible) return@pointerInput
                    awaitEachGesture {
                        val vt = VelocityTracker()
                        val down = awaitFirstDown(requireUnconsumed = false)
                        vt.addPosition(down.uptimeMillis, down.position)

                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            pressAnim.animateTo(1f, BiliPaiGlassSprings.crisp())
                        }
                        hapticPolicy.start(
                            position = lensPos.value,
                            itemCount = slotCount,
                            touchSlopSlots = (touchSlopPx / slotWidthPx.coerceAtLeast(1f)) * 0.35f
                        )

                        var dragged = false
                        var activePointerId = down.id

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == activePointerId }
                                ?: event.changes.firstOrNull()
                                ?: break
                            activePointerId = change.id
                            if (!change.pressed) {
                                vt.addPosition(change.uptimeMillis, change.position)
                                break
                            }
                            vt.addPosition(change.uptimeMillis, change.position)
                            val dx = change.positionChange().x
                            val totalDx = change.position.x - down.position.x
                            if (!dragged && abs(totalDx) > touchSlopPx * 0.45f) {
                                dragged = true
                                isDragging = true
                                val fingerSlot = ((change.position.x - innerPadPx) / slotWidthPx - 0.5f)
                                    .coerceIn(0f, 2f)
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    lensPos.snapTo(fingerSlot)
                                }
                            }
                            if (dragged) {
                                change.consume()
                                val rawNextPos = lensPos.value + dx / slotWidthPx
                                val nextPos = rawNextPos.coerceIn(0f, 2f)
                                val vxPx = vt.calculateVelocity().x
                                dragVelocitySlotsPerSec = (vxPx / slotWidthPx).coerceIn(-14f, 14f)
                                val overDrag = when {
                                    rawNextPos < 0f -> (rawNextPos - 0f) * slotWidthPx
                                    rawNextPos > 2f -> (rawNextPos - 2f) * slotWidthPx
                                    else -> 0f
                                }
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    lensPos.snapTo(nextPos)
                                    val nextRubber = if (overDrag != 0f) {
                                        (dockRubberX.value + overDrag * 0.65f).coerceIn(-120f, 120f)
                                    } else {
                                        dockRubberX.value * 0.82f
                                    }
                                    dockRubberX.snapTo(nextRubber)
                                }
                                if (hapticPolicy.update(nextPos, SystemClock.uptimeMillis())) {
                                    haptics?.perform(HapticKind.NAV)
                                }
                            }
                        }

                        hapticPolicy.finish()
                        val releaseVxSlots = (vt.calculateVelocity().x / slotWidthPx).coerceIn(-12f, 12f)
                        isDragging = false
                        dragVelocitySlotsPerSec = 0f

                        val targetSlot = if (dragged) {
                            (lensPos.value + releaseVxSlots * 0.085f).roundToInt().coerceIn(0, 2)
                        } else {
                            ((down.position.x - innerPadPx) / slotWidthPx).toInt().coerceIn(0, 2)
                        }

                        val nextTab = MainTab.fromIndex(targetSlot)
                        if (nextTab != latestSelected) {
                            if (!dragged) haptics?.perform(HapticKind.NAV)
                            latestOnSelect(nextTab)
                        } else if (!dragged) {
                            haptics?.perform(HapticKind.TICK)
                        }

                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            launch {
                                lensPos.animateTo(
                                    targetValue = targetSlot.toFloat(),
                                    animationSpec = BiliPaiGlassSprings.settle(),
                                    initialVelocity = releaseVxSlots
                                )
                            }
                            launch { pressAnim.animateTo(0f, BiliPaiGlassSprings.expand()) }
                            launch { dockRubberX.animateTo(0f, spring(0.68f, Spring.StiffnessMediumLow)) }
                        }
                    }
                }
        ) {
            // 0. 扁平平级底座层：纯净胶囊液态玻璃折射表面（移除硬边叠层阴影，与子层平级解耦）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .liquidGlassSurface(
                        backdrop = backdrop,
                        isDark = isDark,
                        shape = capsuleShape,
                        blurDp = 14.dp,
                        refractHeightDp = 16.dp,
                        refractAmountDp = 20.dp,
                        pressBoost = 0f,
                        enableDispersionInDark = true
                    )
            )

            // 1~3. 内部等分槽容器（平级并列：可见图标行 / 隐藏高亮采样行 / 跟手液滴透镜）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPad)
            ) {
            // 1. 可见底栏三等分纯图标行
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MainTab.entries.forEach { tab ->
                    val isSelected = tab == selectedTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics(mergeDescendants = true) {
                                role = Role.Tab
                                selected = isSelected
                                contentDescription = "${tab.label}标签页"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val coverage = (1f - abs(lensPos.value - tab.index.toFloat())).coerceIn(0f, 1f)
                        val iconVec = navIconFor(tab, filled = coverage > 0.5f)
                        val baseTint = if (isDark) {
                            Color(0xFFD6E0F5).copy(alpha = 0.62f + 0.38f * coverage)
                        } else {
                            Color(0xFF283248).copy(alpha = 0.58f + 0.42f * coverage)
                        }
                        val activeTint = if (appTheme.isDark == isDark) appTheme.navActiveTint else if (isDark) Color(0xFF9AC2FF) else Color(0xFF2454B5)
                        val blendedTint = androidx.compose.ui.graphics.lerp(baseTint, activeTint, coverage)
                        Icon(
                            imageVector = iconVec,
                            contentDescription = null,
                            tint = blendedTint,
                            modifier = Modifier
                                .size(26.dp)
                                .graphicsLayer {
                                    val s = 1f + 0.08f * coverage
                                    scaleX = s
                                    scaleY = s
                                }
                        )
                    }
                }
            }

            // 2. 隐藏的激活态高亮图标导出层（真实挂载 layerBackdrop(activeTabsBackdrop)，供液滴透镜放大折射采样）
            if (backdrop != null && !a11y.reduceTransparency && dockBlurEffect != null) {
                val activeHighlightColor = if (appTheme.isDark == isDark) appTheme.navActiveTint else if (isDark) Color(0xFFA8CBFF) else Color(0xFF1F4EB2)
                Row(
                    modifier = Modifier
                        .alpha(0f)
                        .fillMaxSize()
                        .layerBackdrop(activeTabsBackdrop)
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { capsuleShape },
                            effects = {
                                renderEffect = dockBlurEffect
                                downscaleFactor = 2
                                padding = NativeGlassBlurCache.padding(dockBlurPx, padding)
                            },
                            onDrawSurface = {
                                drawRect(
                                    if (appTheme.isDark == isDark) appTheme.glassBody.copy(alpha = 0.56f)
                                    else if (isDark) Color(0xFF12192B).copy(alpha = 0.50f)
                                    else Color.White.copy(alpha = 0.58f)
                                )
                            }
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MainTab.entries.forEach { tab ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = navIconFor(tab, filled = true),
                                contentDescription = null,
                                tint = activeHighlightColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            // 3. 可移动的玻璃液滴透镜（含顶部镜面弧、底部冷光焦散、左右冷暖色散内缘、悬浮投影、跟手拉伸与速度剪切形变）
            val lensHeight = dockHeight - innerPad * 2
            val lensRefractHPx = with(density) { 11.dp.toPx() }
            val lensRefractAmtPx = with(density) { 15.dp.toPx() }

            Box(
                modifier = Modifier
                    .width(slotWidth)
                    .height(lensHeight)
                    .graphicsLayer {
                        translationX = lensPos.value * slotWidthPx
                        val vel = if (a11y.reduceMotion) 0f else dragVelocitySlotsPerSec
                        val stretch = (abs(vel) / 10f * 0.18f).coerceIn(0f, 0.18f)
                        val bloom = pressAnim.value
                        // BiliPai 64/56/78 液滴绽放：按住/滑动时透镜纵向溢出胶囊外框，释放阻尼回落
                        scaleX = (1f + bloom * 0.14f) * (1f + stretch)
                        scaleY = (1f + bloom * 0.24f) * (1f - stretch * 0.32f)
                        rotationZ = (vel * 0.32f).coerceIn(-2.8f, 2.8f)
                    }
                    .let { base ->
                        if (dropletBackdrop != null && !a11y.reduceTransparency) {
                            base.drawBackdrop(
                                backdrop = dropletBackdrop,
                                shape = { capsuleShape },
                                effects = {
                                    val dynamicFactor = (0.42f + 0.58f * pressAnim.value).coerceIn(0.42f, 1f)
                                    shuhuiLiquidLens(
                                        refractionHeight = lensRefractHPx * dynamicFactor,
                                        refractionAmount = lensRefractAmtPx * dynamicFactor,
                                        depthEffect = true,
                                        chromaticAberration = if (isDark) 0.62f else 0.32f
                                    )
                                },
                                onDrawSurface = {
                                    val bloom = pressAnim.value
                                    drawRect(
                                        color = if (isDark) {
                                            Color.White.copy(alpha = (0.14f - bloom * 0.05f).coerceAtLeast(0.06f))
                                        } else {
                                            Color.White.copy(alpha = (0.58f - bloom * 0.24f).coerceAtLeast(0.28f))
                                        }
                                    )
                                }
                            )
                        } else {
                            base
                                .clip(capsuleShape)
                                .background(
                                    if (isDark) Color.White.copy(alpha = 0.14f)
                                    else Color.White.copy(alpha = 0.68f),
                                    capsuleShape
                                )
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val shearX = if (a11y.reduceMotion) 0f else (dragVelocitySlotsPerSec * 0.014f).coerceIn(-0.11f, 0.11f)
                    withTransform({
                        if (abs(shearX) > 0.001f) {
                            val m = Matrix()
                            m.values[Matrix.SkewX] = shearX
                            transform(m)
                        }
                    }) {
                        val cr = CornerRadius(size.height / 2f, size.height / 2f)
                        // 顶部镜面弧
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.White.copy(alpha = if (isDark) 0.52f else 0.88f),
                                0.34f to Color.Transparent
                            ),
                            topLeft = Offset(3.dp.toPx(), 1.2.dp.toPx()),
                            size = Size(size.width - 6.dp.toPx(), size.height * 0.45f),
                            cornerRadius = cr
                        )
                        // 底部冷光焦散（夜间显蓝色焦散）
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                0.52f to Color.Transparent,
                                1.0f to if (isDark) Color(0xFF4CA0FF).copy(alpha = 0.46f)
                                else Color(0xFFD6E6FF).copy(alpha = 0.32f)
                            ),
                            topLeft = Offset(4.dp.toPx(), size.height * 0.48f),
                            size = Size(size.width - 8.dp.toPx(), size.height * 0.50f),
                            cornerRadius = cr
                        )
                        // 左右冷暖色散内缘
                        val rimScale = if (isDark) 1.0f else 0.38f
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                0.0f to Color(0xFFFFB273).copy(alpha = 0.48f * rimScale),
                                0.22f to Color.Transparent,
                                0.78f to Color.Transparent,
                                1.0f to Color(0xFF70B8FF).copy(alpha = 0.56f * rimScale)
                            ),
                            topLeft = Offset(0.8.dp.toPx(), 0.8.dp.toPx()),
                            size = Size(size.width - 1.6.dp.toPx(), size.height - 1.6.dp.toPx()),
                            cornerRadius = cr,
                            style = Stroke(width = 1.15.dp.toPx())
                        )
                    }
                }
            }
            }
        }
    }
}

private fun navIconFor(tab: MainTab, filled: Boolean): ImageVector = when (tab) {
    MainTab.SHELF -> if (filled) Icons.Rounded.AutoStories else Icons.Outlined.AutoStories
    MainTab.DISCOVER -> if (filled) Icons.Rounded.Explore else Icons.Outlined.Explore
    MainTab.STATS -> if (filled) Icons.Rounded.BarChart else Icons.Outlined.BarChart
}

@Composable
fun LiquidGlassTopHeader(
    title: String,
    subtitle: String? = null,
    isDark: Boolean = LocalIsDarkGlass.current,
    leadingContent: (@Composable () -> Unit)? = null,
    onSubtitleClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit
) {
    val appTheme = LocalAppTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        if (leadingContent != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                leadingContent()
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 10.sp,
                        letterSpacing = 0.2.sp,
                        color = (if (appTheme.isDark == isDark) appTheme.textSecondary else if (isDark) Color(0xFF8C9BB5) else Color(0xFF6C768A)).copy(alpha = 0.78f),
                        modifier = if (onSubtitleClick != null) {
                            Modifier
                                .clip(Capsule())
                                .clickable(onClick = onSubtitleClick)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        } else Modifier
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                    color = if (appTheme.isDark == isDark) appTheme.textPrimary else if (isDark) Color(0xFFF3F6FC) else Color(0xFF171C26)
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 12.sp,
                        color = if (appTheme.isDark == isDark) appTheme.textSecondary else if (isDark) Color(0xFF8C9BB5) else Color(0xFF6C768A)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .height(44.dp)
                .liquidGlassSurface(
                    backdrop = LocalInnerBackdrop.current,
                    isDark = isDark,
                    shape = Capsule(),
                    blurDp = 16.dp,
                    refractHeightDp = 9.dp,
                    refractAmountDp = 12.dp
                )
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = actions
        )
    }
}

@Composable
fun GlassIslandIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null
) {
    val isDark = LocalIsDarkGlass.current
    val haptics = LocalHapticEngine.current
    val a11y = LocalAccessibilityPrefs.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && !a11y.reduceMotion) 1.12f else 1f,
        animationSpec = BiliPaiGlassSprings.crisp(),
        label = "islandBtnScale"
    )
    Box(
        modifier = modifier
            .size(36.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(Capsule())
            .background(
                if (isPressed) (if (isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.72f))
                else Color.Transparent,
                Capsule()
            )
            .border(
                width = if (isPressed) 0.75.dp else 0.dp,
                color = if (isPressed) (if (isDark) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.90f)) else Color.Transparent,
                shape = Capsule()
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button
            ) {
                haptics?.perform(HapticKind.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: if (isDark) Color(0xFFE6EEFC) else Color(0xFF202838),
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * 规格 1.5 底部抽屉式液态玻璃面板（位于内容录制子树外部，采样 LocalChromeBackdrop，内部子组件自动隔离重复模糊）
 */
@Composable
fun LiquidGlassBottomSheet(
    visible: Boolean,
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    fullHeightFraction: Float = 0.88f,
    scrollableBody: Boolean = true,
    solidContainerForWebView: Boolean = false,
    headerTrailing: (@Composable RowScope.() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val chromeBackdrop = LocalChromeBackdrop.current
    val a11y = LocalAccessibilityPrefs.current
    val haptics = LocalHapticEngine.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val maxSheetHeight = screenHeightDp * fullHeightFraction.coerceIn(0.45f, 0.94f)
    val scope = rememberCoroutineScope()
    val dragOffsetY = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible) dragOffsetY.snapTo(0f)
    }

    if (visible && LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(onBack = onDismiss)
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(if (a11y.reduceMotion) 0 else 200)),
        exit = fadeOut(tween(if (a11y.reduceMotion) 0 else 180))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (isDark) 0.56f else 0.34f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            val sheetShape = RoundedRectangle(28.dp)
            CompositionLocalProvider(
                LocalInnerBackdrop provides null,
                LocalChromeBackdrop provides null
            ) {
                val containerMod = if (solidContainerForWebView) {
                    val baseMod = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxSheetHeight)
                        .let { m ->
                            if (dragOffsetY.value > 0.5f) {
                                m.graphicsLayer { translationY = dragOffsetY.value.coerceAtLeast(0f) }
                            } else m
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .clip(sheetShape)
                        .background(if (isDark) Color(0xFF12161E) else Color.White)
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    baseMod
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxSheetHeight)
                        .graphicsLayer {
                            translationY = dragOffsetY.value.coerceAtLeast(0f)
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .liquidGlassSurface(
                            backdrop = chromeBackdrop,
                            isDark = isDark,
                            shape = sheetShape,
                            blurDp = 24.dp,
                            refractHeightDp = 12.dp,
                            refractAmountDp = 14.dp,
                            surfaceAlphaOverride = if (isDark) 0.84f else 0.90f
                        )
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                }
                Column(
                    modifier = containerMod
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        if (dragOffsetY.value > 130.dp.toPx()) {
                                            haptics?.perform(HapticKind.SNAP)
                                            onDismiss()
                                        } else {
                                            scope.launch {
                                                dragOffsetY.animateTo(0f, BiliPaiGlassSprings.settle())
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            dragOffsetY.animateTo(0f, BiliPaiGlassSprings.settle())
                                        }
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            dragOffsetY.snapTo((dragOffsetY.value + dragAmount).coerceAtLeast(0f))
                                        }
                                    }
                                )
                            }
                            .padding(top = 10.dp, start = 20.dp, end = 16.dp, bottom = 12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .size(width = 38.dp, height = 4.5.dp)
                                .clip(Capsule())
                                .background(
                                    if (isDark) Color.White.copy(alpha = 0.24f)
                                    else Color.Black.copy(alpha = 0.16f)
                                )
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDark) Color(0xFFF3F6FC) else Color(0xFF171C26)
                                )
                                if (!subtitle.isNullOrBlank()) {
                                    Text(
                                        text = subtitle,
                                        fontSize = 12.sp,
                                        color = if (isDark) Color(0xFF8F9EB8) else Color(0xFF697488)
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                headerTrailing?.invoke(this)
                                GlassIslandIconButton(
                                    icon = Icons.Outlined.Close,
                                    contentDescription = "关闭面板",
                                    onClick = onDismiss
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.6.dp)
                            .background(
                                if (isDark) Color.White.copy(alpha = 0.08f)
                                else Color.Black.copy(alpha = 0.06f)
                            )
                    )

                    val bodyMod = if (scrollableBody) {
                        Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    } else {
                        Modifier
                            .weight(1f, fill = true)
                            .fillMaxWidth()
                    }
                    Column(
                        modifier = bodyMod,
                        content = content
                    )

                    if (bottomBar != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.6.dp)
                                .background(
                                    if (isDark) Color.White.copy(alpha = 0.08f)
                                    else Color.Black.copy(alpha = 0.06f)
                                )
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            bottomBar()
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ToastBannerHost(
    toast: ToastMessage?,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkGlass.current
    val chromeBackdrop = LocalChromeBackdrop.current
    val a11y = LocalAccessibilityPrefs.current
    AnimatedVisibility(
        visible = toast != null,
        enter = if (a11y.reduceMotion) fadeIn(tween(0)) else slideInVertically { -it } + fadeIn(),
        exit = if (a11y.reduceMotion) fadeOut(tween(0)) else slideOutVertically { -it } + fadeOut(),
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 12.dp, start = 20.dp, end = 20.dp)
    ) {
        toast?.let { msg ->
            val (accent, icon) = when (msg.level) {
                ToastLevel.SUCCESS -> Color(0xFF28B463) to Icons.Outlined.CheckCircle
                ToastLevel.INFO -> Color(0xFF3B82F6) to Icons.Outlined.Info
                ToastLevel.WARN -> Color(0xFFF59E0B) to Icons.Outlined.WarningAmber
                ToastLevel.ERROR -> Color(0xFFEF4444) to Icons.Outlined.ErrorOutline
            }
            Row(
                modifier = Modifier
                    .liquidGlassSurface(
                        backdrop = chromeBackdrop,
                        isDark = isDark,
                        shape = Capsule(),
                        blurDp = 20.dp,
                        surfaceAlphaOverride = if (isDark) 0.84f else 0.90f
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = msg.text
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(19.dp)
                )
                Text(
                    text = msg.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isDark) Color(0xFFF2F6FC) else Color(0xFF1A2130)
                )
            }
        }
    }
}

/**
 * 全应用统一开关配色：去除 Material3 默认冷淡紫关闭轨道，与日/夜宣纸液态玻璃主题协调一致。
 */
@Composable
fun shuHuiSwitchColors(): SwitchColors {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    return SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = accent,
        checkedBorderColor = accent,
        uncheckedThumbColor = if (isDark) Color(0xFFC5D0E2) else Color.White,
        uncheckedTrackColor = if (isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.12f),
        uncheckedBorderColor = Color.Transparent
    )
}
