package com.kyant.shapes

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp

/**
 * 标准 Compose CornerBasedShape 连续胶囊与圆角矩形包装，完全兼容 miuix-blur 与 AGSL SDF 折射计算
 */
fun Capsule(): CornerBasedShape = RoundedCornerShape(percent = 50)

fun RoundedRectangle(radius: Dp): CornerBasedShape = RoundedCornerShape(radius)
