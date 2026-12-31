package com.shuhui.reader.ui.reader

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.LiquidGlassBottomSheet
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.glass.liquidGlassSurface
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.BookItem
import com.shuhui.reader.core.model.BookmarkEntry
import com.shuhui.reader.core.model.GlossaryTerm
import com.shuhui.reader.core.model.HapticKind
import com.shuhui.reader.core.model.ReaderPrefs
import com.shuhui.reader.core.model.ReaderThemePreset
import com.shuhui.reader.core.model.TtsEngineMode
import com.shuhui.reader.core.reader.ReadingBlock
import com.shuhui.reader.core.reader.ReadingBlockKind
import com.shuhui.reader.core.tts.EdgeTtsEngine
import com.shuhui.reader.core.tts.TtsUiState
import com.shuhui.reader.ui.discover.ShuhuiMiniMascot
import com.shuhui.reader.ui.sheets.AiPillActionButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 构建带「听书逐句高亮」的 AnnotatedString（借鉴语阅：读着听、听着读，进度接得上）
 */
fun buildSentenceHighlightedText(
    fullText: String,
    activeSentence: String,
    accentColor: Color
) = buildAnnotatedString {
    if (activeSentence.isBlank()) {
        append(fullText)
        return@buildAnnotatedString
    }
    val start = fullText.indexOf(activeSentence)
    if (start < 0) {
        append(fullText)
        return@buildAnnotatedString
    }
    val end = (start + activeSentence.length).coerceAtMost(fullText.length)
    append(fullText.substring(0, start))
    withStyle(
        SpanStyle(
            background = accentColor.copy(alpha = 0.28f),
            fontWeight = FontWeight.Medium
        )
    ) {
        append(fullText.substring(start, end))
    }
    append(fullText.substring(end))
}

/**
 * 专注模式（借鉴小龟阅读 Torto Focus Mode）：
 * - 按 Reading IR 语义块呈现（标题 / 引文竖线 / 代码块 / 脚注 / 段落）
 * - 当前语义块稳稳锚定在视线黄金区并高亮，前后段落柔和淡化（消除长短段视线跳动）
 * - 原生集成双语对照（原文 / 双语 / 仅译文）与听书逐句高亮跟随
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FocusModeReaderView(
    book: BookItem,
    chapterIndex: Int,
    chapterTitle: String,
    blocks: List<ReadingBlock>,
    activeBlockIndex: Int,
    onActiveBlockChange: (Int) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onToggleMenu: () -> Unit,
    onLongPressBlock: (ReadingBlock) -> Unit,
    ttsState: TtsUiState,
    bilingualMode: Int,
    translations: Map<Int, String>,
    isTranslatingPage: Boolean,
    bodyTextStyle: TextStyle,
    themePreset: ReaderThemePreset,
    prefs: ReaderPrefs,
    customWallpaperBitmap: Bitmap?,
    clockText: String,
    batteryPercent: Int
) {
    val haptics = LocalHapticEngine.current
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = activeBlockIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
    )
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val topAnchorPad = (screenH * 0.24f).coerceIn(110.dp, 220.dp)
    val bottomAnchorPad = (screenH * 0.42f).coerceIn(200.dp, 360.dp)

    val safeActive = activeBlockIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))

    LaunchedEffect(chapterIndex, safeActive) {
        if (blocks.isNotEmpty()) {
            listState.animateScrollToItem(safeActive)
        }
    }

    // 听书时自动将焦点块跟随到正在朗读的段落
    LaunchedEffect(ttsState.isPlaying, ttsState.currentParagraphIndex) {
        if (ttsState.isPlaying && ttsState.currentParagraphIndex in blocks.indices && ttsState.currentParagraphIndex != safeActive) {
            onActiveBlockChange(ttsState.currentParagraphIndex)
        }
    }

    val chapterFrac = ((safeActive + 1).toFloat() / blocks.size.coerceAtLeast(1).toFloat()).coerceIn(0.01f, 1f)
    val bookProgress = ((chapterIndex.toFloat() + chapterFrac) / book.chapters.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(themePreset.paperBg)
    ) {
        PaperWallpaperBackground(
            themePreset = themePreset,
            wallpaperId = prefs.wallpaperId,
            customWallpaperBitmap = customWallpaperBitmap,
            wallpaperAlpha = prefs.wallpaperAlpha
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            ReaderTopStatusHeader(
                chapterTitle = "$chapterTitle · 专注模式",
                progress = bookProgress,
                themePreset = themePreset,
                horizontalMargin = prefs.pageMarginDp.dp
            )

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = prefs.pageMarginDp.dp,
                        end = prefs.pageMarginDp.dp,
                        top = topAnchorPad,
                        bottom = bottomAnchorPad
                    ),
                    verticalArrangement = Arrangement.spacedBy((prefs.paragraphSpacingDp + 4f).dp)
                ) {
                    itemsIndexed(blocks, key = { idx, _ -> "$chapterIndex:$idx" }) { idx, block ->
                        val isFocused = idx == safeActive
                        val blockAlpha by animateFloatAsState(
                            targetValue = if (isFocused) 1f else 0.28f,
                            animationSpec = tween(220),
                            label = "focusAlpha"
                        )
                        val isTtsActive = ttsState.isPlaying && ttsState.currentParagraphIndex == idx
                        val activeSentence = if (isTtsActive) ttsState.currentSentenceText else ""
                        val translated = translations[idx]

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(blockAlpha)
                                .clip(RoundedRectangle(16.dp))
                                .background(
                                    if (isFocused) themePreset.accent.copy(alpha = if (themePreset.isDark) 0.13f else 0.075f)
                                    else Color.Transparent
                                )
                                .border(
                                    width = if (isFocused) 1.dp else 0.dp,
                                    color = if (isFocused) themePreset.accent.copy(alpha = 0.26f) else Color.Transparent,
                                    shape = RoundedRectangle(16.dp)
                                )
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        if (idx != safeActive) {
                                            haptics?.perform(HapticKind.TICK)
                                            onActiveBlockChange(idx)
                                        } else {
                                            onToggleMenu()
                                        }
                                    },
                                    onLongClick = {
                                        haptics?.perform(HapticKind.LONG)
                                        onActiveBlockChange(idx)
                                        onLongPressBlock(block)
                                    }
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            ReadingIrBlockContent(
                                block = block,
                                bodyTextStyle = bodyTextStyle,
                                themePreset = themePreset,
                                activeSentence = activeSentence,
                                bilingualMode = bilingualMode,
                                translatedText = translated,
                                isTranslating = isFocused && bilingualMode != 0 && translated == null && isTranslatingPage
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                        ) {
                            if (chapterIndex > 0) {
                                SmallReaderPillButton("上一章", themePreset, onPrevChapter)
                            }
                            if (chapterIndex + 1 < book.chapters.size) {
                                SmallReaderPillButton("下一章", themePreset, onNextChapter)
                            }
                        }
                    }
                }

                // 底部轻量专注步进控制条（上一段 / 下一段）
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 18.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallGlassChip("上一段", themePreset.isDark, enabled = safeActive > 0 || chapterIndex > 0) {
                        haptics?.perform(HapticKind.TICK)
                        if (safeActive > 0) onActiveBlockChange(safeActive - 1) else onPrevChapter()
                    }
                    SmallGlassChip("下一段", themePreset.isDark, enabled = safeActive + 1 < blocks.size || chapterIndex + 1 < book.chapters.size) {
                        haptics?.perform(HapticKind.TICK)
                        if (safeActive + 1 < blocks.size) onActiveBlockChange(safeActive + 1) else onNextChapter()
                    }
                }
            }

            ReaderBottomStatusFooter(
                batteryPercent = batteryPercent,
                pageText = "第 ${safeActive + 1}/${blocks.size.coerceAtLeast(1)} 段 · ${(bookProgress * 100).roundToInt()}%",
                clockText = clockText,
                themePreset = themePreset,
                horizontalMargin = prefs.pageMarginDp.dp
            )
        }
    }
}

/**
 * 统一 Reading IR 块级排版渲染器（标题 / 引文竖线 / 代码块 / 脚注 / 段落 + 双语对照 + 听书逐句高亮）
 */
@Composable
fun ReadingIrBlockContent(
    block: ReadingBlock,
    bodyTextStyle: TextStyle,
    themePreset: ReaderThemePreset,
    activeSentence: String = "",
    bilingualMode: Int = 0,
    translatedText: String? = null,
    isTranslating: Boolean = false
) {
    val showOriginal = bilingualMode != 2 || translatedText.isNullOrBlank()
    val showTranslation = bilingualMode != 0 && (!translatedText.isNullOrBlank() || isTranslating)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showOriginal) {
            when (block.kind) {
                ReadingBlockKind.HEADING -> {
                    Text(
                        text = buildSentenceHighlightedText(block.text, activeSentence, themePreset.accent),
                        style = bodyTextStyle.copy(
                            fontSize = (bodyTextStyle.fontSize.value + 3.5f).sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = (bodyTextStyle.fontSize.value * 1.45f).sp,
                            textIndent = androidx.compose.ui.text.style.TextIndent.None
                        ),
                        color = themePreset.textPrimary
                    )
                }
                ReadingBlockKind.QUOTE -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(10.dp))
                            .background(themePreset.accent.copy(alpha = if (themePreset.isDark) 0.10f else 0.06f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .heightIn(min = 24.dp)
                                .clip(Capsule())
                                .background(themePreset.accent.copy(alpha = 0.72f))
                        )
                        Text(
                            text = buildSentenceHighlightedText(block.text, activeSentence, themePreset.accent),
                            style = bodyTextStyle.copy(
                                fontStyle = FontStyle.Italic,
                                fontSize = (bodyTextStyle.fontSize.value - 0.8f).sp,
                                textIndent = androidx.compose.ui.text.style.TextIndent.None
                            ),
                            color = themePreset.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                ReadingBlockKind.CODE -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(10.dp))
                            .background(if (themePreset.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = block.text,
                            style = bodyTextStyle.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = (bodyTextStyle.fontSize.value - 2.5f).sp,
                                lineHeight = (bodyTextStyle.fontSize.value * 1.35f).sp,
                                textIndent = androidx.compose.ui.text.style.TextIndent.None
                            ),
                            color = themePreset.textPrimary
                        )
                    }
                }
                ReadingBlockKind.FOOTNOTE -> {
                    Text(
                        text = block.text,
                        style = bodyTextStyle.copy(
                            fontSize = (bodyTextStyle.fontSize.value - 3f).sp,
                            lineHeight = (bodyTextStyle.fontSize.value * 1.35f).sp,
                            textIndent = androidx.compose.ui.text.style.TextIndent.None
                        ),
                        color = themePreset.textSecondary.copy(alpha = 0.78f)
                    )
                }
                ReadingBlockKind.PARAGRAPH -> {
                    Text(
                        text = buildSentenceHighlightedText(block.text, activeSentence, themePreset.accent),
                        style = bodyTextStyle
                    )
                }
            }
        }

        if (showTranslation) {
            if (!translatedText.isNullOrBlank()) {
                Text(
                    text = translatedText,
                    style = bodyTextStyle.copy(
                        fontSize = if (bilingualMode == 2) bodyTextStyle.fontSize else (bodyTextStyle.fontSize.value - 1.5f).sp,
                        color = if (bilingualMode == 2) themePreset.textPrimary else themePreset.textSecondary.copy(alpha = 0.86f),
                        textIndent = androidx.compose.ui.text.style.TextIndent.None
                    ),
                    modifier = if (bilingualMode == 1) {
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(8.dp))
                            .background(themePreset.accent.copy(alpha = if (themePreset.isDark) 0.09f else 0.05f))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    } else Modifier.fillMaxWidth()
                )
            } else if (isTranslating) {
                Text(
                    text = "小荟正在对照翻译…",
                    fontSize = 12.sp,
                    color = themePreset.accent.copy(alpha = 0.8f)
                )
            }
        }
    }
}

/**
 * 隔天重开「小荟 · 不剧透前情提要」悬浮卡（借鉴语阅）
 */
@Composable
fun NoSpoilerRecapCard(
    visible: Boolean,
    isLoading: Boolean,
    recapText: String?,
    errorText: String?,
    isDark: Boolean,
    accent: Color,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(visible = visible, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    isDark = isDark,
                    shape = RoundedRectangle(20.dp),
                    blurDp = 22.dp
                )
                .border(
                    width = 0.9.dp,
                    color = accent.copy(alpha = if (isDark) 0.34f else 0.24f),
                    shape = RoundedRectangle(20.dp)
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    ShuhuiMiniMascot(
                        sizeDp = 28.dp,
                        tint = accent,
                        pose = if (isLoading) {
                            com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
                        } else {
                            com.shuhui.reader.ui.discover.ShuhuiMascotPose.READ
                        }
                    )
                    Text(
                        text = "小荟 · 前情提要",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1A2233)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "重新生成",
                        tint = accent,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable(enabled = !isLoading) { onRefresh() }
                    )
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "收起",
                        tint = if (isDark) Color(0xFF9FB0C9) else Color(0xFF64748B),
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { onDismiss() }
                    )
                }
            }

            when {
                isLoading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = accent, modifier = Modifier.size(14.dp))
                        Text(
                            text = "正在回顾你已读过的章节（绝不剧透后文）…",
                            fontSize = 12.5.sp,
                            color = if (isDark) Color(0xFFB5C4DB) else Color(0xFF55637A)
                        )
                    }
                }
                !errorText.isNullOrBlank() -> {
                    Text(text = errorText, fontSize = 12.5.sp, color = Color(0xFFEF4444))
                }
                !recapText.isNullOrBlank() -> {
                    Text(
                        text = recapText,
                        fontSize = 13.sp,
                        lineHeight = 19.5.sp,
                        color = if (isDark) Color(0xFFDCE5F5) else Color(0xFF283448)
                    )
                }
            }
        }
    }
}

/**
 * 听书语音引擎与微软自然音色选择器（免 Key 在线自然语音 / 离线 Kokoro / 系统语音）
 */
@Composable
fun EdgeTtsEngineSelectorCard(
    selectedMode: TtsEngineMode,
    selectedEdgeVoiceId: String,
    onSelectMode: (TtsEngineMode) -> Unit,
    onSelectEdgeVoice: (String) -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val haptics = LocalHapticEngine.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(18.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "听书语音引擎（逐句高亮无缝衔接）",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isDark) Color(0xFFE7EFFC) else Color(0xFF1F2838)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TtsEngineMode.entries.forEach { mode ->
                val sel = selectedMode == mode
                Box(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(if (sel) accent else if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.055f))
                        .clickable {
                            haptics?.perform(HapticKind.TOGGLE)
                            onSelectMode(mode)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (sel) "✓ ${mode.label}" else mode.label,
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (sel) Color.White else if (isDark) Color(0xFFD6E0F2) else Color(0xFF2A3448)
                    )
                }
            }
        }
        if (selectedMode == TtsEngineMode.EDGE_ONLINE) {
            Text(
                text = "微软自然音色（免 Key · 自动预取下一句 · 断网自动兜底）",
                fontSize = 11.5.sp,
                color = if (isDark) Color(0xFF9EB0CC) else Color(0xFF60708A)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                EdgeTtsEngine.VOICE_OPTIONS.forEach { v ->
                    val sel = v.id == selectedEdgeVoiceId
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(if (sel) accent.copy(alpha = if (isDark) 0.34f else 0.16f) else if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f))
                            .border(
                                0.75.dp,
                                if (sel) accent.copy(alpha = 0.55f) else Color.Transparent,
                                Capsule()
                            )
                            .clickable {
                                haptics?.perform(HapticKind.TICK)
                                onSelectEdgeVoice(v.id)
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "${v.shortName} · ${v.description}",
                            fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (sel) accent else if (isDark) Color(0xFFD6E0F2) else Color(0xFF334155)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 本书术语表与双语译文缓存管理弹层（借鉴小龟阅读 Torto：清译文缓存时保留术语表）
 */
@Composable
fun BookGlossarySheet(
    visible: Boolean,
    bookTitle: String,
    terms: List<GlossaryTerm>,
    isExtracting: Boolean,
    onAddTerm: (GlossaryTerm) -> Unit,
    onDeleteTerm: (GlossaryTerm) -> Unit,
    onAutoExtractChapterTerms: () -> Unit,
    onClearTranslationCache: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    var srcInput by remember { mutableStateOf("") }
    var dstInput by remember { mutableStateOf("") }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "本书术语表与双语设置",
        subtitle = "《$bookTitle》 · 翻译自动保持人名与术语一致",
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    AiPillActionButton(
                        text = if (isExtracting) "提取中…" else "AI 提取本章术语",
                        isPrimary = true,
                        fillWidth = true,
                        onClick = { if (!isExtracting) onAutoExtractChapterTerms() }
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    AiPillActionButton(
                        text = "清空译文缓存",
                        isPrimary = false,
                        fillWidth = true,
                        onClick = onClearTranslationCache
                    )
                }
            }

            // 手动新增术语
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextField(
                    value = srcInput,
                    onValueChange = { srcInput = it },
                    placeholder = { Text("原文词", fontSize = 12.sp) },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                        unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    shape = RoundedRectangle(12.dp),
                    modifier = Modifier.weight(1f)
                )
                TextField(
                    value = dstInput,
                    onValueChange = { dstInput = it },
                    placeholder = { Text("固定译名", fontSize = 12.sp) },
                    singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                        unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    shape = RoundedRectangle(12.dp),
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(Capsule())
                        .background(accent)
                        .clickable {
                            val s = srcInput.trim()
                            val d = dstInput.trim()
                            if (s.isNotEmpty() && d.isNotEmpty()) {
                                onAddTerm(GlossaryTerm(s, d))
                                srcInput = ""
                                dstInput = ""
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = "添加术语", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            if (terms.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ShuhuiMiniMascot(
                        sizeDp = 32.dp,
                        tint = accent,
                        pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.IDLE
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "暂无术语，点上方「AI 提取本章术语」或手动添加",
                        fontSize = 12.5.sp,
                        color = if (isDark) Color(0xFF96A7C2) else Color(0xFF64748B)
                    )
                }
            } else {
                terms.forEach { term ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(12.dp))
                            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${term.source}  →  ${term.target}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1A2233)
                            )
                            if (term.note.isNotBlank()) {
                                Text(
                                    text = term.note,
                                    fontSize = 11.5.sp,
                                    color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "删除术语",
                            tint = Color(0xFFEF4444).copy(alpha = 0.85f),
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { onDeleteTerm(term) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * 书摘导出引擎（借鉴语阅：Markdown / Obsidian Callout / 高清液态玻璃书摘图片卡片保存至相册并分享）
 */
object HighlightExportHelper {

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    fun buildMarkdown(book: BookItem, marks: List<BookmarkEntry>): String = buildString {
        appendLine("# 《${book.title}》读书笔记")
        appendLine()
        appendLine("- 作者：${book.author}")
        appendLine("- 当前进度：${(book.progress * 100).roundToInt()}%")
        appendLine("- 导出时间：${dateFmt.format(Date())}")
        appendLine()
        marks.forEachIndexed { idx, bm ->
            appendLine("## ${idx + 1}. ${bm.chapterTitle.ifBlank { "第 ${bm.chapterIndex + 1} 章" }}")
            appendLine()
            appendLine("> ${bm.quoteText.replace("\n", "\n> ")}")
            appendLine()
            appendLine("- 位置：第 ${bm.chapterIndex + 1} 章 · 第 ${bm.pageIndex + 1} 页 · ${dateFmt.format(Date(bm.createdAt))}")
            appendLine()
        }
    }

    fun buildObsidianCallout(book: BookItem, marks: List<BookmarkEntry>): String = buildString {
        appendLine("---")
        appendLine("book: \"[[${book.title}]]\"")
        appendLine("author: \"[[${book.author}]]\"")
        appendLine("tags: [读书笔记, 书荟]")
        appendLine("progress: ${(book.progress * 100).roundToInt()}%")
        appendLine("---")
        appendLine()
        marks.forEach { bm ->
            appendLine("> [!quote] ${bm.chapterTitle.ifBlank { "第 ${bm.chapterIndex + 1} 章" }} · 第 ${bm.pageIndex + 1} 页")
            bm.quoteText.lines().forEach { line ->
                appendLine("> $line")
            }
            appendLine()
        }
    }

    fun shareText(context: Context, title: String, content: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, content)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(Intent.createChooser(intent, "分享或导出笔记")) }
    }

    /**
     * 用原生 Canvas 渲染 1080×1440 高清液态玻璃书摘卡片并写入系统相册（Pictures/ShuHui），同时返回可分享 Uri
     */
    fun saveAndShareQuoteCard(
        context: Context,
        bookTitle: String,
        author: String,
        chapterTitle: String,
        quoteText: String
    ): Uri? {
        val width = 1080
        val height = 1440
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)

        // 柔和温润宣纸渐变底色
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(0xFFF6F1E7.toInt(), 0xFFEDE6DA.toInt(), 0xFFE6EEF8.toInt()),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // 玻璃卡片容器
        val cardRect = RectF(84f, 128f, width - 84f, height - 128f)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xEBFDFBF7.toInt()
            setShadowLayer(42f, 0f, 18f, 0x221E293B)
        }
        canvas.drawRoundRect(cardRect, 48f, 48f, shadowPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = 0x44FFFFFF
        }
        canvas.drawRoundRect(cardRect, 48f, 48f, borderPaint)

        // 引号装饰
        val quoteMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3563C8.toInt()
            textSize = 148f
            typeface = Typeface.SERIF
        }
        canvas.drawText("“", 142f, 300f, quoteMarkPaint)

        // 正文摘录（自动换行，防溢出）
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1E293B.toInt()
            textSize = 46f
            typeface = Typeface.SERIF
        }
        val cleanQuote = quoteText.trim().take(280).let { if (quoteText.length > 280) "$it…" else it }
        val textLayout = StaticLayout.Builder.obtain(cleanQuote, 0, cleanQuote.length, bodyPaint, width - 300)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(24f, 1.0f)
            .setMaxLines(12)
            .build()
        canvas.save()
        canvas.translate(150f, 340f)
        textLayout.draw(canvas)
        canvas.restore()

        // 底部分割线与书名署名
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x283563C8
            strokeWidth = 3f
        }
        canvas.drawLine(150f, height - 340f, width - 150f, height - 340f, linePaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF182234.toInt()
            textSize = 40f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        canvas.drawText("《${bookTitle.take(22)}》", 150f, height - 266f, titlePaint)

        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF5A6780.toInt()
            textSize = 30f
            typeface = Typeface.SANS_SERIF
        }
        val metaLine = buildString {
            append(author.ifBlank { "书荟藏书" })
            if (chapterTitle.isNotBlank()) append(" · ${chapterTitle.take(18)}")
        }
        canvas.drawText(metaLine, 150f, height - 210f, metaPaint)

        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF3563C8.toInt()
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("书荟 · 静心悦读", width - 360f, height - 210f, brandPaint)

        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "shuhui_quote_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ShuHui")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(shareIntent, "分享书摘卡片"))
            uri
        }.getOrNull().also {
            bmp.recycle()
        }
    }
}
