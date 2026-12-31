package com.shuhui.reader.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.model.BOOK_COVER_PALETTES
import com.shuhui.reader.core.model.BookItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * 规格 1.2 竖版精装书籍封面组件：
 * - 支持本地封面图 / 在线代理封面图 / 自动提取主色 / 多套高定典藏封面配色
 * - 短书名（1–7 字中文）优雅竖排书签帖呈现，长书名精装横排呈现
 * - 拟真装帧书脊压痕与柔光边缘高光
 */
// 本地封面内存 LRU 缓存（上限 24MB，彻底消除书架滑动时反复解码磁盘大图导致的 GC 卡顿）
private val localCoverBitmapCache = object : LruCache<String, Bitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
}

@Composable
fun BookCoverCard(
    title: String,
    author: String,
    paletteIndex: Int,
    customColorArgb: Int? = null,
    localCoverPath: String? = null,
    remoteBitmap: Bitmap? = null,
    cornerRadius: Dp = 12.dp,
    isHeroLarge: Boolean = false,
    modifier: Modifier = Modifier
) {
    val shape = remember(cornerRadius) { RoundedRectangle(cornerRadius) }
    val cachedLocal = remember(localCoverPath) {
        if (!localCoverPath.isNullOrBlank()) localCoverBitmapCache.get(localCoverPath)?.takeIf { !it.isRecycled } else null
    }
    val localBmp by produceState<Bitmap?>(initialValue = cachedLocal, localCoverPath) {
        if (localCoverPath.isNullOrBlank()) {
            value = null
        } else if (cachedLocal != null) {
            value = cachedLocal
        } else {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(localCoverPath)
                    if (f.exists()) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(f.absolutePath, bounds)
                        val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
                        var sample = 1
                        while (maxEdge / sample > 1280) sample *= 2
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        BitmapFactory.decodeFile(f.absolutePath, opts)?.also { bmp ->
                            localCoverBitmapCache.put(localCoverPath, bmp)
                        }
                    } else null
                }.getOrNull()
            }
        }
    }

    val activeBitmap = localBmp ?: remoteBitmap
    val palette = remember(paletteIndex, customColorArgb, title) {
        val base = BOOK_COVER_PALETTES[abs(paletteIndex) % BOOK_COVER_PALETTES.size]
        if (customColorArgb != null) {
            val c = Color(customColorArgb)
            base.copy(
                topColor = c,
                bottomColor = Color(
                    red = (c.red * 0.62f).coerceIn(0f, 1f),
                    green = (c.green * 0.62f).coerceIn(0f, 1f),
                    blue = (c.blue * 0.65f).coerceIn(0f, 1f),
                    alpha = 1f
                )
            )
        } else base
    }

    val isShortVerticalTitle = remember(title) {
        title.length in 1..7 && title.any { it.code in 0x4E00..0x9FFF }
    }

    Box(
        modifier = modifier
            .aspectRatio(0.70f)
            .shadow(
                elevation = if (isHeroLarge) 22.dp else 8.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.25f),
                spotColor = Color.Black.copy(alpha = 0.32f)
            )
            .clip(shape)
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(palette.topColor, palette.bottomColor),
                    start = Offset(0f, 0f),
                    end = Offset(300f, 500f)
                )
            )
            .border(0.7.dp, Color.White.copy(alpha = 0.22f), shape)
    ) {
        if (activeBitmap != null) {
            Image(
                bitmap = activeBitmap.asImageBitmap(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // 精装典藏几何暗纹装饰
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = palette.spineAccent.copy(alpha = 0.10f),
                    radius = size.width * 0.56f,
                    center = Offset(size.width * 0.85f, size.height * 0.82f)
                )
                // 古籍线装风暗线
                val spineX = if (isHeroLarge) 18.dp.toPx() else 11.dp.toPx()
                drawLine(
                    color = Color.White.copy(alpha = 0.16f),
                    start = Offset(spineX, 0f),
                    end = Offset(spineX, size.height),
                    strokeWidth = 1.dp.toPx()
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isCompactThumb = !isHeroLarge && maxWidth < 74.dp

                if (isCompactThumb) {
                    // 小尺寸榜单缩略封面：居中精装横排书名，彻底杜绝竖排裁切与作者透出
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title,
                            fontFamily = FontFamily.Serif,
                            fontSize = 10.5.sp,
                            lineHeight = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.titleColor,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                } else if (isShortVerticalTitle) {
                    // 短书名竖排书签帖（右上宣纸牌笺）
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(
                                top = if (isHeroLarge) 22.dp else 12.dp,
                                end = if (isHeroLarge) 22.dp else 12.dp
                            )
                            .clip(RoundedRectangle(if (isHeroLarge) 8.dp else 5.dp))
                            .background(Color(0xFFFBF6EC).copy(alpha = 0.93f))
                            .border(
                                0.8.dp,
                                palette.spineAccent.copy(alpha = 0.75f),
                                RoundedRectangle(if (isHeroLarge) 8.dp else 5.dp)
                            )
                            .padding(
                                horizontal = if (isHeroLarge) 10.dp else 6.dp,
                                vertical = if (isHeroLarge) 14.dp else 8.dp
                            )
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(if (isHeroLarge) 3.dp else 1.dp)
                        ) {
                            title.forEach { ch ->
                                Text(
                                    text = ch.toString(),
                                    fontFamily = FontFamily.Serif,
                                    fontSize = if (isHeroLarge) 20.sp else 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF1F2430),
                                    lineHeight = if (isHeroLarge) 22.sp else 14.5.sp
                                )
                            }
                        }
                    }

                    // 左下作者题跋（预留右下进度胶囊空间，避免长作者名如「圣埃克苏佩里」被遮挡）
                    Text(
                        text = author,
                        fontSize = if (isHeroLarge) 13.sp else 10.sp,
                        color = palette.titleColor.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(
                                start = if (isHeroLarge) 26.dp else 14.dp,
                                bottom = if (isHeroLarge) 18.dp else 10.dp,
                                end = if (isHeroLarge) 16.dp else 46.dp
                            )
                    )
                } else {
                // 长书名现代编辑风横排
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = if (isHeroLarge) 28.dp else 16.dp,
                            end = if (isHeroLarge) 20.dp else 11.dp,
                            top = if (isHeroLarge) 26.dp else 14.dp,
                            bottom = if (isHeroLarge) 20.dp else 11.dp
                        ),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        fontFamily = FontFamily.Serif,
                        fontSize = if (isHeroLarge) 21.sp else 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = if (isHeroLarge) 27.sp else 17.5.sp,
                        color = palette.titleColor,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = author,
                        fontSize = if (isHeroLarge) 13.sp else 10.sp,
                        color = palette.titleColor.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = if (isHeroLarge) 0.dp else 36.dp)
                    )
                }
            }
            }
        }

        // 拟真书脊立体折光遮罩（无论图片或生成封面均有精装质感）
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.White.copy(alpha = 0.18f),
                    0.04f to Color.Black.copy(alpha = 0.16f),
                    0.08f to Color.White.copy(alpha = 0.10f),
                    0.16f to Color.Transparent
                )
            )
        }
    }
}

@Composable
fun BookItemCover(
    book: BookItem,
    isHeroLarge: Boolean = false,
    cornerRadius: Dp = 12.dp,
    modifier: Modifier = Modifier
) {
    BookCoverCard(
        title = book.title,
        author = book.author,
        paletteIndex = book.paletteIndex,
        customColorArgb = book.customCoverColorArgb,
        localCoverPath = book.coverImagePath,
        cornerRadius = cornerRadius,
        isHeroLarge = isHeroLarge,
        modifier = modifier
    )
}
