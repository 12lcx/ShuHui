package com.shuhui.reader.core.haptics

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shuhui.reader.core.model.HapticKind
import com.shuhui.reader.core.model.HapticStrength
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 分层触觉引擎（完整实现规格书：三档强度；tick/nav/tap/toggle/snap/long/double 分型；速率限流）
 */
class HapticEngine(
    context: Context,
    private val viewProvider: () -> View?,
    private val strengthProvider: () -> HapticStrength
) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    private var lastTriggerMs = 0L

    fun perform(kind: HapticKind) {
        val strength = strengthProvider()
        if (strength == HapticStrength.OFF) return
        val now = SystemClock.uptimeMillis()
        val minGap = when (kind) {
            HapticKind.TICK -> 24L
            HapticKind.NAV -> 48L
            else -> 32L
        }
        if (now - lastTriggerMs < minGap) return
        lastTriggerMs = now

        val vib = vibrator
        if (vib != null && runCatching { vib.hasVibrator() }.getOrDefault(false)) {
            val scale = strength.amplitudeScale
            val usedPrimitive = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    kind in setOf(HapticKind.TICK, HapticKind.NAV, HapticKind.SNAP) &&
                    vib.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_TICK,
                        VibrationEffect.Composition.PRIMITIVE_CLICK
                    )
                ) {
                    val comp = VibrationEffect.startComposition()
                    when (kind) {
                        HapticKind.TICK -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, (0.45f * scale).coerceIn(0.1f, 1f))
                        HapticKind.NAV -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.65f * scale).coerceIn(0.15f, 1f))
                        HapticKind.SNAP -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.85f * scale).coerceIn(0.2f, 1f))
                        else -> {}
                    }
                    vib.vibrate(comp.compose())
                    true
                } else false
            }.getOrDefault(false)
            if (usedPrimitive) return

            val effect = when (kind) {
                HapticKind.TICK -> VibrationEffect.createOneShot(9L, (75 * scale).roundToInt().coerceIn(1, 255))
                HapticKind.NAV -> VibrationEffect.createOneShot(13L, (130 * scale).roundToInt().coerceIn(1, 255))
                HapticKind.TAP -> VibrationEffect.createOneShot(14L, (120 * scale).roundToInt().coerceIn(1, 255))
                HapticKind.TOGGLE -> VibrationEffect.createOneShot(18L, (165 * scale).roundToInt().coerceIn(1, 255))
                HapticKind.SNAP -> VibrationEffect.createOneShot(16L, (195 * scale).roundToInt().coerceIn(1, 255))
                HapticKind.LONG -> VibrationEffect.createOneShot(28L, (215 * scale).roundToInt().coerceIn(1, 255))
                HapticKind.DOUBLE -> VibrationEffect.createWaveform(
                    longArrayOf(0L, 12L, 42L, 16L),
                    intArrayOf(
                        0,
                        (135 * scale).roundToInt().coerceIn(1, 255),
                        0,
                        (200 * scale).roundToInt().coerceIn(1, 255)
                    ),
                    -1
                )
            }
            runCatching { vib.vibrate(effect) }
        } else {
            val view = viewProvider() ?: return
            val constant = when (kind) {
                HapticKind.LONG -> HapticFeedbackConstants.LONG_PRESS
                else -> HapticFeedbackConstants.CLOCK_TICK
            }
            view.performHapticFeedback(constant)
        }
    }
}

/**
 * 源自 BiliPai 的底部液滴透镜跨槽触觉策略：
 * 在半槽边界两侧各保留 8% 槽宽滞回（±0.58f），抑制指尖微抖反复触发；50ms 速率限流。
 */
class LiquidDockHapticPolicy {
    private var count = 0
    private var slot = 0
    private var origin = 0f
    private var slop = 0f
    private var active = false
    private var lastFeedbackMs: Long? = null

    fun start(position: Float, itemCount: Int, touchSlopSlots: Float) {
        count = itemCount.coerceAtLeast(0)
        origin = if (position.isFinite()) position.coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat()) else 0f
        slot = origin.roundToInt()
        slop = touchSlopSlots.coerceAtLeast(0f)
        active = false
        lastFeedbackMs = null
    }

    fun update(position: Float, nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (count <= 1 || !position.isFinite()) return false
        val value = position.coerceIn(0f, (count - 1).toFloat())
        val starting = !active && abs(value - origin) > slop
        if (!active && !starting) return false
        active = true
        val next = when {
            value > slot + 0.58f || value < slot - 0.58f -> value.roundToInt().coerceIn(0, count - 1)
            else -> slot
        }
        val crossed = next != slot
        slot = next
        if (!crossed) return false
        if (lastFeedbackMs?.let { nowMs - it < 50L } == true) return false
        lastFeedbackMs = nowMs
        return true
    }

    fun finish() {
        count = 0
        active = false
        lastFeedbackMs = null
    }
}

@Immutable
data class SystemAccessibilityPrefs(
    val reduceMotion: Boolean = false,
    val reduceTransparency: Boolean = false,
    val highContrast: Boolean = false,
    val screenReaderEnabled: Boolean = false
)

val LocalHapticEngine = staticCompositionLocalOf<HapticEngine?> { null }
val LocalAccessibilityPrefs = staticCompositionLocalOf { SystemAccessibilityPrefs() }

@Composable
fun rememberHapticEngine(strength: HapticStrength): HapticEngine {
    val context = LocalContext.current
    val view = LocalView.current
    val latestStrength = rememberUpdatedState(strength)
    val latestView = rememberUpdatedState(view)
    return remember(context) {
        HapticEngine(
            context = context,
            viewProvider = { latestView.value },
            strengthProvider = { latestStrength.value }
        )
    }
}

@Composable
fun rememberSystemAccessibilityPrefs(): State<SystemAccessibilityPrefs> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember(context) { mutableStateOf(readAccessibilityPrefs(context)) }
    // 仅在返回前台（ON_RESUME）时刷新无障碍偏好，避免每 2.5 秒后台轮询 Binder 耗电
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                state.value = readAccessibilityPrefs(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return state
}

private fun readAccessibilityPrefs(context: Context): SystemAccessibilityPrefs {
    val animScale = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    val highTextContrast = runCatching {
        Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) == 1
    }.getOrDefault(false)
    val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    val screenReader = am?.isEnabled == true &&
        !am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).isNullOrEmpty()
    return SystemAccessibilityPrefs(
        reduceMotion = animScale <= 0.05f,
        reduceTransparency = highTextContrast,
        highContrast = highTextContrast,
        screenReaderEnabled = screenReader
    )
}
