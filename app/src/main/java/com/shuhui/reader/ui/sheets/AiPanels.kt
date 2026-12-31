package com.shuhui.reader.ui.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.ai.AiChannelEndpoint
import com.shuhui.reader.core.ai.AiService
import kotlinx.coroutines.launch
import com.shuhui.reader.core.ai.OfflineModelStage
import com.shuhui.reader.core.ai.OfflineTranslateUiState
import com.shuhui.reader.core.glass.BiliPaiGlassSprings
import com.shuhui.reader.core.glass.GlassIslandIconButton
import com.shuhui.reader.core.glass.LiquidGlassBottomSheet
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.glass.shuHuiSwitchColors
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.*

/**
 * 规格 4.5 AI 知识梳理面板：
 * - 三视图切换：知识卡片（5 种标签色调）、流程图（编号轨道 + 箭头）、思维导图（可缩放 0.6–2.0 + 2D 拖动浏览）
 * - 铁律：本章梳理只出「知识卡片 + 流程图」，不出思维导图；全书梳理三视图均可！
 * - 支持底部多轮追问（保留最近 7 条历史，SSE 流式回答）
 * - 支持一键导出/分享 Markdown
 * - 失败可重试并可一键打开 API 设置检查
 */
@Composable
fun AiInsightBottomSheet(
    visible: Boolean,
    isBookLevel: Boolean, // true = 全书导图与梳理, false = 本章梳理
    bookTitle: String,
    record: AiSummaryRecord?,
    isLoading: Boolean,
    errorMessage: String?,
    followUpHistory: List<ChatTurn>,
    streamingAnswer: String,
    isAskingFollowUp: Boolean,
    defaultViewPref: String,
    onRetry: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onSendFollowUp: (String) -> Unit,
    onExportMarkdown: () -> String,
    onShowToast: (String, ToastLevel) -> Unit,
    onDismiss: () -> Unit,
    podcastIsLoading: Boolean = false,
    podcastIsPlaying: Boolean = false,
    podcastScript: String = "",
    podcastError: String? = null,
    onTogglePodcast: () -> Unit = {},
    isLoadingDetails: Boolean = false,
    onMoveToBackground: (() -> Unit)? = null,
    onSaveAsNote: (() -> Unit)? = null,
    isSavedAsNote: Boolean = false
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val haptics = LocalHapticEngine.current

    // 本章严禁出思维导图，全书默认可优先展示思维导图或用户偏好视图
    var activeTab by remember(isBookLevel, visible) {
        mutableStateOf(
            if (isBookLevel) {
                if (defaultViewPref in setOf("cards", "flow", "mindmap")) defaultViewPref else "mindmap"
            } else {
                if (defaultViewPref == "flow") "flow" else "cards"
            }
        )
    }
    var questionInput by remember { mutableStateOf("") }

    LiquidGlassBottomSheet(
        visible = visible,
        title = if (isLoading) "小荟正在帮你梳理…" else "小荟帮你梳理好啦",
        subtitle = record?.let { "《$bookTitle》· ${it.title}" } ?: "《$bookTitle》",
        onDismiss = onDismiss,
        fullHeightFraction = 0.90f,
        headerTrailing = {
            com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                sizeDp = 34.dp,
                pose = when {
                    isLoading -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
                    record != null -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.HAPPY
                    else -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.READ
                }
            )
            if (record != null) {
                GlassIslandIconButton(
                    icon = Icons.Outlined.IosShare,
                    contentDescription = "导出 Markdown",
                    onClick = {
                        val md = onExportMarkdown()
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("书荟 AI 梳理 Markdown", md))
                        onShowToast("已复制 Markdown 并打开系统分享", ToastLevel.SUCCESS)
                        runCatching {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/markdown"
                                putExtra(Intent.EXTRA_SUBJECT, "《$bookTitle》AI 梳理笔记")
                                putExtra(Intent.EXTRA_TEXT, md)
                            }
                            context.startActivity(Intent.createChooser(send, "导出 Markdown 笔记"))
                        }
                    }
                )
                GlassIslandIconButton(
                    icon = Icons.Outlined.Refresh,
                    contentDescription = "重新生成",
                    onClick = onRetry
                )
            }
        },
        bottomBar = if (record != null) {
            {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = questionInput,
                        onValueChange = { questionInput = it },
                        placeholder = { Text("向小荟继续追问本篇内容…", fontSize = 13.sp) },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                            unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                    )
                    GlassIslandIconButton(
                        icon = Icons.AutoMirrored.Outlined.Send,
                        contentDescription = "发送追问",
                        tint = accent,
                        onClick = {
                            val q = questionInput.trim()
                            if (q.isNotEmpty() && !isAskingFollowUp) {
                                haptics?.perform(HapticKind.TAP)
                                questionInput = ""
                                onSendFollowUp(q)
                            }
                        }
                    )
                }
            }
        } else null
    ) {
        when {
            isLoading -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    ) {
                        com.shuhui.reader.ui.discover.ShuhuiWalkingLoader(
                            isDark = isDark,
                            progress = 0,
                            statusText = if (isBookLevel) "小荟正在帮你提炼全书脉络" else "小荟正在先整理摘要与播客稿",
                            pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
                        )
                    }
                    if (onMoveToBackground != null) {
                        AiPillActionButton(
                            text = "后台梳理，好了通知我",
                            isPrimary = false,
                            onClick = {
                                haptics?.perform(HapticKind.TAP)
                                onMoveToBackground()
                            }
                        )
                    }
                }
            }
            errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = errorMessage,
                        fontSize = 14.sp,
                        color = Color(0xFFEF4444)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AiPillActionButton("重试生成", isPrimary = true, onClick = onRetry)
                        AiPillActionButton("检查 API 设置", isPrimary = false, onClick = onOpenAiSettings)
                    }
                }
            }
            record != null -> {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // 核心提炼卡（配色随主题统一）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(18.dp))
                            .background(accent.copy(alpha = if (isDark) 0.16f else 0.09f))
                            .border(
                                0.8.dp,
                                accent.copy(alpha = if (isDark) 0.30f else 0.22f),
                                RoundedRectangle(18.dp)
                            )
                            .padding(15.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = record.headline,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDark) Color(0xFFF3F7FF) else Color(0xFF1E1A16)
                                )
                            }
                            if (!isBookLevel) {
                                Row(
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(
                                            if (podcastIsPlaying) accent
                                            else accent.copy(alpha = if (isDark) 0.22f else 0.14f)
                                        )
                                        .clickable(enabled = !podcastIsLoading) {
                                            haptics?.perform(HapticKind.TAP)
                                            onTogglePodcast()
                                        }
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (podcastIsPlaying) Icons.Outlined.Stop else Icons.Outlined.Headphones,
                                        contentDescription = "听2分钟",
                                        tint = if (podcastIsPlaying) Color.White else accent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = when {
                                            podcastIsLoading -> "生成中"
                                            podcastIsPlaying -> "停止"
                                            else -> "听2分钟"
                                        },
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (podcastIsPlaying) Color.White else accent,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Text(
                            text = record.summary,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = if (isDark) Color(0xFFDCE4F2) else Color(0xFF3E352C)
                        )
                        val displayPodcast = podcastScript.ifBlank { record.podcastScript }
                        if (displayPodcast.isNotBlank() || !podcastError.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(12.dp))
                                    .background(if (isDark) Color.Black.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.65f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = podcastError ?: "🎧 ${displayPodcast.take(160)}${if (displayPodcast.length > 160) "…" else ""}",
                                    fontSize = 12.sp,
                                    lineHeight = 17.5.sp,
                                    color = if (podcastError != null) Color(0xFFDC2626) else if (isDark) Color(0xFFD5E0F2) else Color(0xFF3D342B)
                                )
                            }
                        }
                        if (onSaveAsNote != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (record.paceTag.isNotBlank()) {
                                    Text(
                                        text = record.paceTag,
                                        fontSize = 11.sp,
                                        color = accent,
                                        modifier = Modifier
                                            .clip(Capsule())
                                            .background(accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                } else {
                                    Spacer(Modifier.width(1.dp))
                                }
                                Row(
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(
                                            if (isSavedAsNote) Color(0xFF10B981).copy(alpha = if (isDark) 0.22f else 0.14f)
                                            else accent.copy(alpha = if (isDark) 0.20f else 0.12f)
                                        )
                                        .clickable(enabled = !isSavedAsNote) {
                                            haptics?.perform(HapticKind.TAP)
                                            onSaveAsNote()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isSavedAsNote) Icons.Outlined.Check else Icons.Outlined.BookmarkAdd,
                                        contentDescription = "存为读书笔记",
                                        tint = if (isSavedAsNote) Color(0xFF10B981) else accent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = if (isSavedAsNote) "已存笔记" else "存为读书笔记",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSavedAsNote) Color(0xFF10B981) else accent
                                    )
                                }
                            }
                        }
                    }

                    val waitingStage2 = isLoadingDetails && record.cards.isEmpty() && record.flow.isEmpty()
                    if (waitingStage2) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(14.dp))
                                .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = accent
                                )
                                Text(
                                    text = "正在补全知识卡片、脉络与思考题…",
                                    fontSize = 12.5.sp,
                                    color = if (isDark) Color(0xFFD5E0F2) else Color(0xFF42506A)
                                )
                            }
                            if (onMoveToBackground != null) {
                                Text(
                                    text = "后台继续",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .clickable { onMoveToBackground() }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        // 二阶段加载占位骨架，避免留白造成「无内容」错觉
                        val skeletonBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f)
                        val skeletonBar = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.065f)
                        repeat(2) { idx ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(16.dp))
                                    .background(skeletonBg)
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(if (idx == 0) 0.36f else 0.44f)
                                        .height(12.dp)
                                        .clip(Capsule())
                                        .background(skeletonBar)
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(if (idx == 0) 0.92f else 0.84f)
                                        .height(10.dp)
                                        .clip(Capsule())
                                        .background(skeletonBar.copy(alpha = skeletonBar.alpha * 0.72f))
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(if (idx == 0) 0.68f else 0.58f)
                                        .height(10.dp)
                                        .clip(Capsule())
                                        .background(skeletonBar.copy(alpha = skeletonBar.alpha * 0.55f))
                                )
                            }
                        }
                    } else {
                        // 视图切换条（本章：知识卡片 + 流程图；全书：思维导图 + 知识卡片 + 流程图）
                        val tabs = if (isBookLevel) {
                            listOf("mindmap" to "思维导图", "cards" to "知识卡片", "flow" to "流程图")
                        } else {
                            listOf("cards" to "知识卡片", "flow" to "流程图")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            tabs.forEach { (id, label) ->
                                val sel = activeTab == id
                                Box(
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(
                                            if (sel) accent
                                            else (if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                                        )
                                        .clickable {
                                            haptics?.perform(HapticKind.TAP)
                                            activeTab = id
                                        }
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF2A3548)
                                    )
                                }
                            }
                        }

                        // 主视图内容
                        when (activeTab) {
                            "mindmap" -> {
                                if (isBookLevel && record.mindmap != null) {
                                    InteractiveZoomableMindMap(
                                        root = record.mindmap,
                                        isDark = isDark
                                    )
                                }
                            }
                            "flow" -> {
                                AiFlowchartTrack(steps = record.flow, isDark = isDark)
                            }
                            else -> {
                                AiKnowledgeCardsColumn(cards = record.cards, isDark = isDark)
                            }
                        }
                    }

                    // 启发思考题（点击可直接向 AI 发起追问！）
                    if (record.questions.isNotEmpty()) {
                        Text(
                            text = "深度思考题（点击即可探讨）",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFF9AB0D4) else Color(0xFF5A6882)
                        )
                        record.questions.forEach { q ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(14.dp))
                                    .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                                    .clickable {
                                        if (!isAskingFollowUp) onSendFollowUp(q)
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lightbulb,
                                    contentDescription = null,
                                    tint = Color(0xFFF59E0B),
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    text = q,
                                    fontSize = 13.sp,
                                    color = if (isDark) Color(0xFFE4ECF8) else Color(0xFF202A3C),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // 追问多轮对话流
                    if (followUpHistory.isNotEmpty() || streamingAnswer.isNotBlank()) {
                        Text(
                            text = "伴读追问",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFF9AB0D4) else Color(0xFF5A6882)
                        )
                        followUpHistory.forEach { turn ->
                            ChatBubbleItem(turn = turn, isDark = isDark)
                        }
                        if (streamingAnswer.isNotBlank()) {
                            ChatBubbleItem(turn = ChatTurn("assistant", streamingAnswer), isDark = isDark)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 知识卡片列表（5 种标签专属色调：核心观点 / 关键人物 / 重要概念 / 情节伏笔 / 金句摘录）
 */
@Composable
private fun AiKnowledgeCardsColumn(
    cards: List<AiKnowledgeCard>,
    isDark: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.forEach { card ->
            val (badgeBg, badgeText) = when (card.tag) {
                "关键人物" -> (if (isDark) Color(0x33F472B6) else Color(0xFFFCE7F3)) to (if (isDark) Color(0xFFF9A8D4) else Color(0xFFBE185D))
                "重要概念" -> (if (isDark) Color(0x3338BDF8) else Color(0xFFE0F2FE)) to (if (isDark) Color(0xFF7DD3FC) else Color(0xFF0369A1))
                "情节伏笔" -> (if (isDark) Color(0x33A78BFA) else Color(0xFFEDE9FE)) to (if (isDark) Color(0xFFC4B5FD) else Color(0xFF6D28D9))
                "金句摘录" -> (if (isDark) Color(0x33FBBF24) else Color(0xFFFEF3C7)) to (if (isDark) Color(0xFFFDE68A) else Color(0xFFB45309))
                else -> (if (isDark) Color(0x3334D399) else Color(0xFFD1FAE5)) to (if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)) // 核心观点
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(16.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.78f))
                    .border(
                        0.7.dp,
                        if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f),
                        RoundedRectangle(16.dp)
                    )
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(badgeBg)
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    ) {
                        Text(card.tag, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = badgeText)
                    }
                    Text(
                        text = card.title,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF192130)
                    )
                }
                Text(
                    text = card.body,
                    fontSize = 13.5.sp,
                    lineHeight = 19.5.sp,
                    color = if (isDark) Color(0xFFD3DEF0) else Color(0xFF334158)
                )
                if (card.quote.isNotBlank()) {
                    Text(
                        text = "「${card.quote}」",
                        fontSize = 12.5.sp,
                        color = if (isDark) Color(0xFF94A7C6) else Color(0xFF63728A)
                    )
                }
            }
        }
    }
}

/**
 * 编号轨道 + 箭头流程图（起因 | 发展 | 转折 | 高潮 | 结论 | 推导）
 */
@Composable
private fun AiFlowchartTrack(
    steps: List<AiFlowStep>,
    isDark: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        steps.forEachIndexed { idx, step ->
            val accent = when (step.kind) {
                "起因" -> Color(0xFF3B82F6)
                "转折" -> Color(0xFFF59E0B)
                "高潮" -> Color(0xFFEF4444)
                "结论" -> Color(0xFF10B981)
                "推导" -> Color(0xFF8B5CF6)
                else -> Color(0xFF06B6D4)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 左侧编号圆轨与向下方向箭头
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(Capsule())
                            .background(accent.copy(alpha = 0.20f))
                            .border(1.2.dp, accent, Capsule()),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${idx + 1}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                    }
                    if (idx < steps.lastIndex) {
                        Canvas(modifier = Modifier.size(14.dp, 36.dp)) {
                            val cx = size.width / 2f
                            drawLine(
                                color = accent.copy(alpha = 0.55f),
                                start = Offset(cx, 2f),
                                end = Offset(cx, size.height - 4f),
                                strokeWidth = 1.8.dp.toPx()
                            )
                            // 箭头尖
                            drawLine(
                                color = accent.copy(alpha = 0.75f),
                                start = Offset(cx - 4.dp.toPx(), size.height - 9.dp.toPx()),
                                end = Offset(cx, size.height - 3.dp.toPx()),
                                strokeWidth = 1.8.dp.toPx()
                            )
                            drawLine(
                                color = accent.copy(alpha = 0.75f),
                                start = Offset(cx + 4.dp.toPx(), size.height - 9.dp.toPx()),
                                end = Offset(cx, size.height - 3.dp.toPx()),
                                strokeWidth = 1.8.dp.toPx()
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 12.dp)
                        .clip(RoundedRectangle(14.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.75f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "[${step.kind}]",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                        Text(
                            text = step.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2233)
                        )
                    }
                    Text(
                        text = step.detail,
                        fontSize = 13.sp,
                        color = if (isDark) Color(0xFFCBD7EB) else Color(0xFF3E4C64)
                    )
                }
            }
        }
    }
}

/**
 * 规格 4.5 可缩放（0.6x–2.0x）+ 可自由拖动浏览的交互式全书思维导图画布
 */
@Composable
private fun InteractiveZoomableMindMap(
    root: AiMindMapNode,
    isDark: Boolean
) {
    var zoom by remember { mutableFloatStateOf(0.95f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    val textMeasurer = rememberTextMeasurer()
    val themeAccent = LocalAppTheme.current.accent

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "双指捏合或点击按钮缩放 (${"%.1f".format(zoom)}x) · 单指拖动浏览",
                fontSize = 11.5.sp,
                color = if (isDark) Color(0xFF93A3BE) else Color(0xFF667388)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AiMiniZoomButton("-") { zoom = (zoom - 0.15f).coerceIn(0.6f, 2.0f) }
                AiMiniZoomButton("重置") {
                    zoom = 0.95f
                    panOffset = Offset.Zero
                }
                AiMiniZoomButton("+") { zoom = (zoom + 0.15f).coerceIn(0.6f, 2.0f) }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .clip(RoundedRectangle(18.dp))
                .background(if (isDark) Color(0xFF0D1424) else Color(0xFFF6F8FC))
                .border(
                    0.8.dp,
                    if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f),
                    RoundedRectangle(18.dp)
                )
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        zoom = (zoom * gestureZoom).coerceIn(0.6f, 2.0f)
                        panOffset += pan
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val baseX = 28.dp.toPx() * zoom + panOffset.x
                val centerY = size.height / 2f + panOffset.y

                // 统计总叶子行数以均匀排布树状坐标
                val level1 = root.children
                val totalLeaves = level1.sumOf { it.children.size.coerceAtLeast(1) }.coerceAtLeast(1)
                val rowGap = 44.dp.toPx() * zoom
                val totalTreeH = totalLeaves * rowGap
                var leafCursorY = centerY - totalTreeH / 2f + rowGap / 2f

                val rootW = 118.dp.toPx() * zoom
                val rootH = 38.dp.toPx() * zoom
                val l1X = baseX + rootW + 46.dp.toPx() * zoom
                val l1W = 132.dp.toPx() * zoom
                val l1H = 34.dp.toPx() * zoom
                val l2X = l1X + l1W + 42.dp.toPx() * zoom
                val l2W = 162.dp.toPx() * zoom
                val l2H = 30.dp.toPx() * zoom

                val branchPalette = listOf(
                    Color(0xFF3B82F6),
                    Color(0xFF10B981),
                    Color(0xFFF59E0B),
                    Color(0xFF8B5CF6),
                    Color(0xFFEC4899),
                    Color(0xFF06B6D4)
                )

                // 绘制一级与二级分支及三次贝塞尔连线
                level1.forEachIndexed { i1, b1 ->
                    val color = branchPalette[i1 % branchPalette.size]
                    val leaves = b1.children
                    val childYs = ArrayList<Float>()
                    if (leaves.isEmpty()) {
                        childYs.add(leafCursorY)
                        leafCursorY += rowGap
                    } else {
                        leaves.forEachIndexed { _, b2 ->
                            val cy = leafCursorY
                            childYs.add(cy)
                            leafCursorY += rowGap

                            // 绘制二级节点胶囊
                            drawRoundRect(
                                color = if (isDark) Color(0xFF1A253D) else Color.White,
                                topLeft = Offset(l2X, cy - l2H / 2f),
                                size = Size(l2W, l2H),
                                cornerRadius = CornerRadius(10.dp.toPx() * zoom)
                            )
                            drawRoundRect(
                                color = color.copy(alpha = 0.55f),
                                topLeft = Offset(l2X, cy - l2H / 2f),
                                size = Size(l2W, l2H),
                                cornerRadius = CornerRadius(10.dp.toPx() * zoom),
                                style = Stroke(width = 1.1.dp.toPx())
                            )
                            val t2 = textMeasurer.measure(
                                text = b2.title.take(14),
                                style = TextStyle(
                                    fontSize = (11.5f * zoom).coerceIn(8f, 22f).sp,
                                    color = if (isDark) Color(0xFFE4ECF8) else Color(0xFF1E283A)
                                )
                            )
                            drawText(
                                t2,
                                topLeft = Offset(
                                    l2X + 10.dp.toPx() * zoom,
                                    cy - t2.size.height / 2f
                                )
                            )
                        }
                    }

                    val b1CenterY = childYs.average().toFloat()

                    // 根节点 -> 一级节点贝塞尔曲线
                    val pRootTo1 = Path().apply {
                        val sx = baseX + rootW
                        val sy = centerY
                        val ex = l1X
                        val ey = b1CenterY
                        moveTo(sx, sy)
                        cubicTo((sx + ex) / 2f, sy, (sx + ex) / 2f, ey, ex, ey)
                    }
                    drawPath(pRootTo1, color = color.copy(alpha = 0.72f), style = Stroke(width = (2.dp.toPx() * zoom)))

                    // 一级节点 -> 各二级节点贝塞尔曲线
                    if (leaves.isNotEmpty()) {
                        childYs.forEach { cy ->
                            val p1To2 = Path().apply {
                                val sx = l1X + l1W
                                val sy = b1CenterY
                                val ex = l2X
                                moveTo(sx, sy)
                                cubicTo((sx + ex) / 2f, sy, (sx + ex) / 2f, cy, ex, cy)
                            }
                            drawPath(p1To2, color = color.copy(alpha = 0.48f), style = Stroke(width = (1.4.dp.toPx() * zoom)))
                        }
                    }

                    // 绘制一级分支节点
                    drawRoundRect(
                        color = color.copy(alpha = if (isDark) 0.25f else 0.14f),
                        topLeft = Offset(l1X, b1CenterY - l1H / 2f),
                        size = Size(l1W, l1H),
                        cornerRadius = CornerRadius(12.dp.toPx() * zoom)
                    )
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(l1X, b1CenterY - l1H / 2f),
                        size = Size(l1W, l1H),
                        cornerRadius = CornerRadius(12.dp.toPx() * zoom),
                        style = Stroke(width = 1.4.dp.toPx())
                    )
                    val t1 = textMeasurer.measure(
                        text = b1.title.take(12),
                        style = TextStyle(
                            fontSize = (12.2f * zoom).coerceIn(8f, 24f).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color.White else Color(0xFF172238)
                        )
                    )
                    drawText(
                        t1,
                        topLeft = Offset(
                            l1X + (l1W - t1.size.width) / 2f,
                            b1CenterY - t1.size.height / 2f
                        )
                    )
                }

                // 绘制中心书名根节点
                drawRoundRect(
                    color = themeAccent,
                    topLeft = Offset(baseX, centerY - rootH / 2f),
                    size = Size(rootW, rootH),
                    cornerRadius = CornerRadius(rootH / 2f)
                )
                val tRoot = textMeasurer.measure(
                    text = root.title.take(10),
                    style = TextStyle(
                        fontSize = (13f * zoom).coerceIn(9f, 26f).sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                )
                drawText(
                    tRoot,
                    topLeft = Offset(
                        baseX + (rootW - tRoot.size.width) / 2f,
                        centerY - tRoot.size.height / 2f
                    )
                )
            }
        }
    }
}

/**
 * 段落 AI 解读多轮对话抽屉（严禁剧透 + 快捷斜杠指令 /总结 /查前文 /提取金句 /白话改写 + 可点击 [第X章·第Y段] 原文引用直跳）
 */
@Composable
fun ParagraphAiSheet(
    visible: Boolean,
    chapterTitle: String,
    selectedQuote: String,
    history: List<ChatTurn>,
    streamingText: String,
    isStreaming: Boolean,
    errorMessage: String?,
    onAskFollowUp: (String) -> Unit,
    onRetryInitial: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onJumpToCitation: (chapterIndex: Int?, paragraphIndex: Int) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    onMoveToBackground: (() -> Unit)? = null,
    onSaveAsNote: ((String) -> Unit)? = null,
    isSavedAsNote: Boolean = false
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    var input by remember { mutableStateOf("") }

    val slashCommands = remember {
        listOf(
            "/总结" to "总结要点",
            "/查前文" to "查前文脉络",
            "/拆解" to "句构/古文拆解",
            "/提取金句" to "提取金句",
            "/白话改写" to "白话改写"
        )
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "小荟和你仔细读一下",
        subtitle = "$chapterTitle · 严守已读进度不剧透",
        onDismiss = onDismiss,
        headerTrailing = {
            com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                sizeDp = 34.dp,
                pose = if (isStreaming) {
                    com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
                } else {
                    com.shuhui.reader.ui.discover.ShuhuiMascotPose.READ
                }
            )
            if (onRefresh != null) {
                GlassIslandIconButton(
                    icon = Icons.Outlined.Refresh,
                    contentDescription = "重新精读",
                    onClick = { if (!isStreaming) onRefresh() }
                )
            }
        },
        bottomBar = {
            val fadeBg = if (isDark) LocalAppTheme.current.glassBody.copy(alpha = 0.96f) else Color(0xFFFAF8F4)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(end = 22.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        slashCommands.forEach { (cmd, label) ->
                            Box(
                                modifier = Modifier
                                    .clip(Capsule())
                                    .background(accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                                    .clickable(enabled = !isStreaming) { onAskFollowUp(cmd) }
                                    .padding(horizontal = 11.dp, vertical = 5.5.dp)
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = accent
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(24.dp)
                            .height(28.dp)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(Color.Transparent, fadeBg)
                                )
                            )
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("问问小荟关于这段的疑惑…", fontSize = 13.sp) },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                            unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                    )
                    GlassIslandIconButton(
                        icon = Icons.AutoMirrored.Outlined.Send,
                        contentDescription = "发送问题",
                        onClick = {
                            val q = input.trim()
                            if (q.isNotEmpty() && !isStreaming) {
                                input = ""
                                onAskFollowUp(q)
                            }
                        }
                    )
                }
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f))
                    .padding(12.dp)
            ) {
                Text(
                    text = "「${selectedQuote.take(220)}${if (selectedQuote.length > 220) "…" else ""}」",
                    fontSize = 13.sp,
                    color = if (isDark) Color(0xFFBDCBE2) else Color(0xFF47556E)
                )
            }

            history.forEach { turn ->
                ChatBubbleItem(turn = turn, isDark = isDark)
                if (turn.role == "assistant") {
                    AiCitationChipsRow(
                        text = turn.content,
                        isDark = isDark,
                        accent = accent,
                        onJumpToCitation = onJumpToCitation
                    )
                }
            }
            if (streamingText.isNotBlank()) {
                ChatBubbleItem(turn = ChatTurn("assistant", streamingText), isDark = isDark)
            } else if (isStreaming) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                            sizeDp = 30.dp,
                            pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
                        )
                        Text("小荟正在品读已读上下文…", fontSize = 13.sp, color = Color.Gray)
                    }
                    if (onMoveToBackground != null) {
                        Text(
                            text = "后台梳理",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accent,
                            modifier = Modifier
                                .clip(Capsule())
                                .background(accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                                .clickable { onMoveToBackground() }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            val latestAssistant = history.lastOrNull { it.role == "assistant" }?.content
            if (!isStreaming && !latestAssistant.isNullOrBlank() && onSaveAsNote != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Row(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(
                                if (isSavedAsNote) Color(0xFF10B981).copy(alpha = if (isDark) 0.22f else 0.14f)
                                else accent.copy(alpha = if (isDark) 0.18f else 0.11f)
                            )
                            .clickable(enabled = !isSavedAsNote) { onSaveAsNote(latestAssistant) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (isSavedAsNote) Icons.Outlined.Check else Icons.Outlined.BookmarkAdd,
                            contentDescription = "存为读书笔记",
                            tint = if (isSavedAsNote) Color(0xFF10B981) else accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isSavedAsNote) "已存读书笔记" else "存为读书笔记",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSavedAsNote) Color(0xFF10B981) else accent
                        )
                    }
                }
            }

            if (errorMessage != null) {
                Text(errorMessage, fontSize = 13.sp, color = Color(0xFFEF4444))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AiPillActionButton("重试解读", isPrimary = true, onClick = onRetryInitial)
                    AiPillActionButton("API 设置", isPrimary = false, onClick = onOpenAiSettings)
                }
            }
        }
    }
}

private val AI_CITATION_REGEX = Regex("""\[(?:第\s*(\d+)\s*章\s*[·・.\-\s]*)?第\s*(\d+)\s*段\]""")

@Composable
private fun AiCitationChipsRow(
    text: String,
    isDark: Boolean,
    accent: Color,
    onJumpToCitation: (chapterIndex: Int?, paragraphIndex: Int) -> Unit
) {
    val hits = remember(text) {
        AI_CITATION_REGEX.findAll(text).mapNotNull { m ->
            val chNum = m.groupValues[1].toIntOrNull()?.let { (it - 1).coerceAtLeast(0) }
            val pNum = m.groupValues[2].toIntOrNull()?.let { (it - 1).coerceAtLeast(0) } ?: return@mapNotNull null
            Triple(m.value, chNum, pNum)
        }.distinctBy { it.first }.take(6).toList()
    }
    if (hits.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        hits.forEach { (label, chIdx, pIdx) ->
            Box(
                modifier = Modifier
                    .clip(Capsule())
                    .background(accent.copy(alpha = if (isDark) 0.22f else 0.12f))
                    .clickable { onJumpToCitation(chIdx, pIdx) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "↗ 跳转 $label",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent
                )
            }
        }
    }
}

/**
 * 独立 AI 设置面板（分组：触发与显示方式 / 默认展示视图 / 模型通道与连接 / 缓存管理）
 */
@Composable
fun AiSettingsBottomSheet(
    visible: Boolean,
    config: AiConfig,
    cachedBookCount: Int,
    cachedBytes: Long,
    testStatusText: String?,
    isTesting: Boolean,
    onSaveConfig: (AiConfig) -> Unit,
    onTestConnection: (AiConfig) -> Unit,
    onClearCache: () -> Unit,
    onDismiss: () -> Unit,
    onTestSingleEndpoint: (suspend (AiChannelEndpoint, String) -> Pair<Boolean, String>)? = null,
    onFetchModels: (suspend (AiChannelEndpoint, String) -> Result<List<String>>)? = null
) {
    var draft by remember(config, visible) { mutableStateOf(config) }
    var channelsSheetOpen by remember(visible) { mutableStateOf(false) }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "AI 设置",
        subtitle = "通道状态 · 触发方式 · 默认视图 · 缓存管理",
        onDismiss = onDismiss,
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    AiPillActionButton(
                        text = if (isTesting) "测试中…" else "测试连接",
                        isPrimary = false,
                        fillWidth = true,
                        onClick = { if (!isTesting) onTestConnection(draft) }
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    AiPillActionButton(
                        text = "保存配置",
                        isPrimary = true,
                        fillWidth = true,
                        onClick = {
                            onSaveConfig(draft)
                            onDismiss()
                        }
                    )
                }
            }
        }
    ) {
        AiSettingsBodyContent(
            draft = draft,
            onDraftChange = { draft = it },
            cachedBookCount = cachedBookCount,
            cachedBytes = cachedBytes,
            testStatusText = testStatusText,
            onOpenChannelsConfig = { channelsSheetOpen = true },
            onClearCache = onClearCache
        )
    }

    AiChannelsConfigSheet(
        visible = visible && channelsSheetOpen,
        config = draft,
        onSaveConfig = { updated ->
            draft = updated
            onSaveConfig(updated)
        },
        onTestAll = onTestConnection,
        isTestingAll = isTesting,
        testAllStatusText = testStatusText,
        onTestSingleEndpoint = onTestSingleEndpoint,
        onFetchModels = onFetchModels,
        onDismiss = { channelsSheetOpen = false }
    )
}

@Composable
internal fun AiSettingsBodyContent(
    draft: AiConfig,
    onDraftChange: (AiConfig) -> Unit,
    cachedBookCount: Int,
    cachedBytes: Long,
    testStatusText: String?,
    onOpenChannelsConfig: () -> Unit,
    onClearCache: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val groupLabelColor = if (isDark) Color(0xFF9EB0CC) else Color(0xFF5D6B82)
    val cardBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ==================== 分组 1：模型通道状态总览卡（点击弹出独立配置窗口） ====================
        AiChannelSummaryCard(
            config = draft,
            testStatusText = testStatusText,
            isDark = isDark,
            accent = accent,
            cardBg = cardBg,
            cardBorder = cardBorder,
            onOpenConfig = onOpenChannelsConfig
        )

        // ==================== 分组 2：触发与显示方式（自动 vs 手动点按钮） ====================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("触发与显示方式", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)

            AiToggleSettingRow(
                title = "章末自动显示 AI 提示",
                desc = "关闭后仅在手动点菜单「AI」按钮时打开",
                checked = draft.autoPrompt,
                isDark = isDark,
                onCheckedChange = { onDraftChange(draft.copy(autoPrompt = it)) }
            )
            AiToggleSettingRow(
                title = "隔天重开自动前情提要",
                desc = "关闭后仅在点「前情提要」按钮时生成",
                checked = draft.autoRecapOnReopen,
                isDark = isDark,
                onCheckedChange = { onDraftChange(draft.copy(autoRecapOnReopen = it)) }
            )
            AiToggleSettingRow(
                title = "阅读页显示 AI 快捷按钮",
                desc = "关闭后隐藏菜单中的 AI 与前情提要入口",
                checked = draft.showAiEntryInReader,
                isDark = isDark,
                onCheckedChange = { onDraftChange(draft.copy(showAiEntryInReader = it)) }
            )
            AiToggleSettingRow(
                title = "后台静默预生成",
                desc = "关闭后完全按需调用，省流量省额度",
                checked = draft.prefetchEnabled,
                isDark = isDark,
                onCheckedChange = { onDraftChange(draft.copy(prefetchEnabled = it)) }
            )
            if (draft.prefetchEnabled) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(14.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.025f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiCompactSubToggleRow(
                        title = "仅在 Wi-Fi 下执行静默预取",
                        desc = "默认开启，避免移动网络消耗流量与额度",
                        checked = draft.prefetchWifiOnly,
                        isDark = isDark,
                        onCheckedChange = { onDraftChange(draft.copy(prefetchWifiOnly = it)) }
                    )
                    AiCompactSubToggleRow(
                        title = "当前章知识梳理",
                        desc = "章内停留 5 秒后悄悄缓存",
                        checked = draft.prefetchChapterSummary,
                        isDark = isDark,
                        onCheckedChange = { onDraftChange(draft.copy(prefetchChapterSummary = it)) }
                    )
                    AiCompactSubToggleRow(
                        title = "下一章梳理预取",
                        desc = "当前章读过半时提前准备",
                        checked = draft.prefetchNextChapter,
                        isDark = isDark,
                        onCheckedChange = { onDraftChange(draft.copy(prefetchNextChapter = it)) }
                    )
                    AiCompactSubToggleRow(
                        title = "前情提要预生成",
                        desc = "退出阅读保存进度时缓存",
                        checked = draft.prefetchRecapOnExit,
                        isDark = isDark,
                        onCheckedChange = { onDraftChange(draft.copy(prefetchRecapOnExit = it)) }
                    )
                    AiCompactSubToggleRow(
                        title = "新书全书思维导图",
                        desc = "导入新书后串行后台生成",
                        checked = draft.prefetchBookMindMap,
                        isDark = isDark,
                        onCheckedChange = { onDraftChange(draft.copy(prefetchBookMindMap = it)) }
                    )
                    AiCompactSubToggleRow(
                        title = "榜单零剧透导读",
                        desc = "榜单加载后静默预热全部书籍",
                        checked = draft.prefetchRankGuides,
                        isDark = isDark,
                        onCheckedChange = { onDraftChange(draft.copy(prefetchRankGuides = it)) }
                    )
                }
            }
        }

        // ==================== 分组 3：默认展示视图 ====================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("梳理默认视图", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("cards" to "知识卡片", "flow" to "脉络流程", "mindmap" to "思维导图").forEach { (id, label) ->
                    val sel = draft.defaultView == id
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(if (sel) accent else Color.Transparent)
                            .clickable { onDraftChange(draft.copy(defaultView = id)) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283246),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // ==================== 分组 4：缓存管理 ====================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "本地 GZIP 压缩缓存",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDark) Color(0xFFEAF0FC) else Color(0xFF1D2536)
                )
                val kbText = if (cachedBytes < 1024) "${cachedBytes} B" else "${"%.1f".format(cachedBytes / 1024f)} KB"
                Text(
                    text = "已归档 $cachedBookCount 本书 · 占用 $kbText",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
            AiPillActionButton("清空缓存", isPrimary = false, onClick = onClearCache)
        }
    }
}

/**
 * 通道测速状态轻量模型（用于独立主力/备选卡片徽章）
 */
data class AiChannelTestState(
    val ok: Boolean? = null, // null=未测试, true=正常, false=失败
    val isTesting: Boolean = false,
    val label: String = "未测试"
)

@Composable
private fun AiChannelSummaryCard(
    config: AiConfig,
    testStatusText: String?,
    isDark: Boolean,
    accent: Color,
    cardBg: Color,
    cardBorder: Color,
    onOpenConfig: () -> Unit
) {
    val effectiveMode = remember(config.channelMode, config.presetId, config.baseUrl) {
        when {
            config.channelMode == "builtin" && AiService.hasBuiltinChannels -> "builtin"
            config.channelMode == "dual" -> "dual"
            config.channelMode == "single" -> "single"
            config.presetId == "builtin" && config.baseUrl.isBlank() && AiService.hasBuiltinChannels -> "builtin"
            else -> "single"
        }
    }
    val primaryPresetName = when (effectiveMode) {
        "builtin" -> AiService.AI_BUILTIN.firstOrNull()?.name ?: "内置主力"
        else -> AiService.AI_PRESETS.firstOrNull { it.id == config.presetId }?.name ?: "自定义"
    }
    val primaryModelName = when (effectiveMode) {
        "builtin" -> AiService.AI_BUILTIN.firstOrNull()?.model.orEmpty()
        else -> config.model.ifBlank {
            AiService.AI_PRESETS.firstOrNull { it.id == config.presetId }?.defaultModel.orEmpty().ifBlank { "未填写" }
        }
    }
    val backupPresetName = when (effectiveMode) {
        "builtin" -> AiService.AI_BUILTIN.getOrNull(1)?.name ?: "内置备选"
        else -> AiService.AI_PRESETS.firstOrNull { it.id == config.backupPresetId }?.name ?: "自定义"
    }
    val backupModelName = when (effectiveMode) {
        "builtin" -> AiService.AI_BUILTIN.getOrNull(1)?.model.orEmpty()
        else -> config.backupModel.ifBlank {
            AiService.AI_PRESETS.firstOrNull { it.id == config.backupPresetId }?.defaultModel.orEmpty().ifBlank { "未填写" }
        }
    }
    val primaryReady = effectiveMode == "builtin" || config.apiKey.isNotBlank() || config.presetId == "ollama"
    val backupReady = effectiveMode == "builtin" || (
        effectiveMode == "dual" && config.backupEnabled && (config.backupApiKey.isNotBlank() || config.backupPresetId == "ollama")
    )
    val headlineText = when {
        effectiveMode == "builtin" -> "内置双通道已就绪"
        effectiveMode == "dual" && primaryReady && backupReady -> "双通道已就绪"
        effectiveMode == "dual" && primaryReady -> "双通道 · 备选待填 Key"
        primaryReady -> "单通道已就绪"
        else -> "待配置 API Key"
    }
    val statusDotColor = when {
        !primaryReady -> Color(0xFFF59E0B)
        effectiveMode == "dual" && !backupReady -> Color(0xFFF59E0B)
        else -> Color(0xFF10B981)
    }
    val strategyBadge = if (config.dualStrategy == "hedged") "并发竞速" else "省额度切换"
    val primaryText = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1B2434)
    val secondaryText = if (isDark) Color(0xFFB5C4DC) else Color(0xFF5D6B82)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(18.dp))
            .background(cardBg)
            .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
            .clickable { onOpenConfig() }
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(statusDotColor)
                )
                Text(
                    text = headlineText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (effectiveMode == "builtin" || effectiveMode == "dual") {
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(accent.copy(alpha = 0.14f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = strategyBadge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accent,
                            maxLines = 1
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .clip(Capsule())
                    .background(accent.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "配置通道",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent
                )
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AiSummarySlotLine(
                role = "主力",
                provider = primaryPresetName,
                model = primaryModelName.substringAfterLast('/'),
                ready = primaryReady,
                isDark = isDark,
                secondaryText = secondaryText
            )
            if (effectiveMode == "builtin" || effectiveMode == "dual") {
                AiSummarySlotLine(
                    role = "备选",
                    provider = backupPresetName,
                    model = backupModelName.substringAfterLast('/'),
                    ready = backupReady,
                    isDark = isDark,
                    secondaryText = secondaryText
                )
            }
        }

        if (!testStatusText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(10.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(
                    text = testStatusText,
                    fontSize = 11.5.sp,
                    color = if (testStatusText.contains("成功") || testStatusText.contains("正常")) Color(0xFF10B981) else Color(0xFFF59E0B),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AiSummarySlotLine(
    role: String,
    provider: String,
    model: String,
    ready: Boolean,
    isDark: Boolean,
    secondaryText: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedRectangle(5.dp))
                .background(if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.06f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = role,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = secondaryText
            )
        }
        Text(
            text = if (ready) "$provider · $model" else "$provider · 待填入 API Key",
            fontSize = 12.sp,
            color = if (ready) secondaryText else Color(0xFFD97706),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * 独立弹出的「模型通道配置」BottomSheet 窗口（开源友好 · 主/备双通道可视化配置）
 */
@Composable
fun AiChannelsConfigSheet(
    visible: Boolean,
    config: AiConfig,
    onSaveConfig: (AiConfig) -> Unit,
    onTestAll: (AiConfig) -> Unit = {},
    isTestingAll: Boolean = false,
    testAllStatusText: String? = null,
    onTestSingleEndpoint: (suspend (AiChannelEndpoint, String) -> Pair<Boolean, String>)? = null,
    onFetchModels: (suspend (AiChannelEndpoint, String) -> Result<List<String>>)? = null,
    onDismiss: () -> Unit,
    showBuiltinOption: Boolean = AiService.hasBuiltinChannels,
    initialPrimaryStatus: AiChannelTestState = AiChannelTestState(),
    initialBackupStatus: AiChannelTestState = AiChannelTestState(),
    initialPrimaryAdvancedExpanded: Boolean = false,
    initialBackupExpanded: Boolean = false
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val scope = rememberCoroutineScope()
    val groupLabelColor = if (isDark) Color(0xFF9EB0CC) else Color(0xFF5D6B82)
    val cardBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)

    var draft by remember(config, visible) {
        val normalizedMode = when {
            config.channelMode == "builtin" && showBuiltinOption -> "builtin"
            config.channelMode == "dual" -> "dual"
            config.channelMode == "single" -> "single"
            showBuiltinOption -> "builtin"
            else -> "single"
        }
        val safePresetId = if (config.presetId == "builtin") "modelscope" else config.presetId.ifBlank { "modelscope" }
        val safePreset = AiService.AI_CONFIGURABLE_PRESETS.firstOrNull { it.id == safePresetId }
        val safeBackupId = config.backupPresetId.ifBlank { "zhipu" }
        val safeBackupPreset = AiService.AI_CONFIGURABLE_PRESETS.firstOrNull { it.id == safeBackupId }
        mutableStateOf(
            config.copy(
                channelMode = normalizedMode,
                presetId = if (normalizedMode == "builtin") config.presetId else safePresetId,
                baseUrl = if (normalizedMode != "builtin" && config.baseUrl.isBlank()) safePreset?.baseUrl.orEmpty() else config.baseUrl,
                model = if (normalizedMode != "builtin" && config.model.isBlank()) safePreset?.defaultModel.orEmpty() else config.model,
                backupPresetId = safeBackupId,
                backupBaseUrl = config.backupBaseUrl.ifBlank { safeBackupPreset?.baseUrl.orEmpty() },
                backupModel = config.backupModel.ifBlank { safeBackupPreset?.defaultModel.orEmpty() }
            )
        )
    }

    var primaryTest by remember(visible) { mutableStateOf(initialPrimaryStatus) }
    var backupTest by remember(visible) { mutableStateOf(initialBackupStatus) }
    var backupExpanded by remember(visible) { mutableStateOf(initialBackupExpanded) }
    var fetchedPrimaryModels by remember(visible) { mutableStateOf<List<String>>(emptyList()) }
    var fetchedBackupModels by remember(visible) { mutableStateOf<List<String>>(emptyList()) }
    var fetchingPrimary by remember(visible) { mutableStateOf(false) }
    var fetchingBackup by remember(visible) { mutableStateOf(false) }

    val modeOptions = remember(showBuiltinOption) {
        buildList {
            add("single" to "单通道")
            add("dual" to "双通道")
            if (showBuiltinOption) add("builtin" to "内置双通道")
        }
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "模型通道配置",
        subtitle = "支持魔搭 / 智谱 / DeepSeek 及任意 OpenAI 兼容接口",
        onDismiss = onDismiss,
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    AiPillActionButton(
                        text = if (isTestingAll) "测试中…" else if (draft.channelMode == "single") "测试连接" else "测试全部",
                        isPrimary = false,
                        fillWidth = true,
                        onClick = { if (!isTestingAll) onTestAll(draft) }
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    AiPillActionButton(
                        text = "保存配置",
                        isPrimary = true,
                        fillWidth = true,
                        onClick = {
                            onSaveConfig(draft)
                            onDismiss()
                        }
                    )
                }
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // 1. 模式切换（单通道 / 双通道 / 内置）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                modeOptions.forEach { (modeId, label) ->
                    val sel = draft.channelMode == modeId
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(if (sel) accent else Color.Transparent)
                            .clickable {
                                var next = draft.copy(channelMode = modeId)
                                if (modeId != "builtin" && (next.presetId == "builtin" || next.presetId.isBlank())) {
                                    val defPreset = AiService.AI_CONFIGURABLE_PRESETS.first()
                                    next = next.copy(
                                        presetId = defPreset.id,
                                        baseUrl = defPreset.baseUrl,
                                        model = defPreset.defaultModel
                                    )
                                }
                                draft = next
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283246),
                            maxLines = 1
                        )
                    }
                }
            }

            if (draft.channelMode == "builtin") {
                AiBuiltinChannelsInfoCard(
                    isDark = isDark,
                    accent = accent,
                    groupLabelColor = groupLabelColor,
                    cardBg = cardBg,
                    cardBorder = cardBorder
                )
                AiDualStrategySelector(
                    strategy = draft.dualStrategy,
                    isDark = isDark,
                    accent = accent,
                    groupLabelColor = groupLabelColor,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    onSelect = { draft = draft.copy(dualStrategy = it) }
                )
            } else {
                // 2. 主力通道卡片
                AiChannelSlotCard(
                    title = if (draft.channelMode == "dual") "主力通道" else "模型通道",
                    roleBadge = if (draft.channelMode == "dual") "主" else null,
                    presetId = draft.presetId,
                    baseUrl = draft.baseUrl,
                    apiKey = draft.apiKey,
                    model = draft.model,
                    customHeadersJson = draft.customHeadersJson,
                    testState = primaryTest,
                    enabled = true,
                    showEnableToggle = false,
                    onToggleEnabled = {},
                    showSwapButton = false,
                    onSwap = {},
                    expanded = true,
                    onToggleExpanded = null,
                    initialAdvancedExpanded = initialPrimaryAdvancedExpanded,
                    fetchedModels = fetchedPrimaryModels,
                    isFetchingModels = fetchingPrimary,
                    onSelectPreset = { preset ->
                        draft = draft.copy(
                            presetId = preset.id,
                            baseUrl = preset.baseUrl,
                            model = preset.defaultModel
                        )
                        fetchedPrimaryModels = emptyList()
                        primaryTest = AiChannelTestState()
                    },
                    onBaseUrlChange = { draft = draft.copy(baseUrl = it) },
                    onApiKeyChange = {
                        draft = draft.copy(apiKey = it)
                        primaryTest = AiChannelTestState()
                    },
                    onModelChange = { draft = draft.copy(model = it) },
                    onHeadersChange = { draft = draft.copy(customHeadersJson = it) },
                    onFetchModels = if (onFetchModels != null) {
                        {
                            val ep = AiService().resolveEndpointFromSlot(draft.presetId, draft.baseUrl, draft.apiKey, draft.model)
                            if (ep != null) {
                                fetchingPrimary = true
                                scope.launch {
                                    onFetchModels(ep, draft.customHeadersJson)
                                        .onSuccess { fetchedPrimaryModels = it }
                                        .onFailure { primaryTest = AiChannelTestState(false, false, "拉取失败") }
                                    fetchingPrimary = false
                                }
                            }
                        }
                    } else null,
                    onTest = {
                        val ep = AiService().resolveEndpointFromSlot(draft.presetId, draft.baseUrl, draft.apiKey, draft.model)
                        if (ep == null) {
                            primaryTest = AiChannelTestState(false, false, "请填写 Base URL")
                        } else if (ep.apiKey.isBlank() && draft.presetId != "ollama") {
                            primaryTest = AiChannelTestState(false, false, "请先填入 Key")
                        } else if (onTestSingleEndpoint != null) {
                            primaryTest = AiChannelTestState(null, true, "测试中…")
                            scope.launch {
                                val (ok, msg) = onTestSingleEndpoint(ep, draft.customHeadersJson)
                                primaryTest = AiChannelTestState(ok, false, msg)
                            }
                        }
                    },
                    testButtonText = if (draft.channelMode == "dual") "测试主力" else "测试连接",
                    isDark = isDark,
                    accent = accent,
                    groupLabelColor = groupLabelColor,
                    cardBg = cardBg,
                    cardBorder = cardBorder
                )

                // 3. 备选通道卡片 & 策略条（仅双通道模式）
                if (draft.channelMode == "dual") {
                    AiChannelSlotCard(
                        title = "备选通道",
                        roleBadge = "备",
                        presetId = draft.backupPresetId,
                        baseUrl = draft.backupBaseUrl,
                        apiKey = draft.backupApiKey,
                        model = draft.backupModel,
                        customHeadersJson = draft.backupCustomHeadersJson,
                        testState = backupTest,
                        enabled = draft.backupEnabled,
                        showEnableToggle = true,
                        onToggleEnabled = { draft = draft.copy(backupEnabled = it) },
                        showSwapButton = true,
                        onSwap = {
                            draft = draft.copy(
                                presetId = draft.backupPresetId,
                                baseUrl = draft.backupBaseUrl,
                                apiKey = draft.backupApiKey,
                                model = draft.backupModel,
                                customHeadersJson = draft.backupCustomHeadersJson,
                                backupPresetId = draft.presetId,
                                backupBaseUrl = draft.baseUrl,
                                backupApiKey = draft.apiKey,
                                backupModel = draft.model,
                                backupCustomHeadersJson = draft.customHeadersJson
                            )
                            val prevP = primaryTest
                            primaryTest = backupTest
                            backupTest = prevP
                            val prevPm = fetchedPrimaryModels
                            fetchedPrimaryModels = fetchedBackupModels
                            fetchedBackupModels = prevPm
                        },
                        expanded = backupExpanded,
                        onToggleExpanded = { backupExpanded = !backupExpanded },
                        initialAdvancedExpanded = false,
                        fetchedModels = fetchedBackupModels,
                        isFetchingModels = fetchingBackup,
                        onSelectPreset = { preset ->
                            draft = draft.copy(
                                backupPresetId = preset.id,
                                backupBaseUrl = preset.baseUrl,
                                backupModel = preset.defaultModel
                            )
                            fetchedBackupModels = emptyList()
                            backupTest = AiChannelTestState()
                        },
                        onBaseUrlChange = { draft = draft.copy(backupBaseUrl = it) },
                        onApiKeyChange = {
                            draft = draft.copy(backupApiKey = it)
                            backupTest = AiChannelTestState()
                        },
                        onModelChange = { draft = draft.copy(backupModel = it) },
                        onHeadersChange = { draft = draft.copy(backupCustomHeadersJson = it) },
                        onFetchModels = if (onFetchModels != null) {
                            {
                                val ep = AiService().resolveEndpointFromSlot(draft.backupPresetId, draft.backupBaseUrl, draft.backupApiKey, draft.backupModel)
                                if (ep != null) {
                                    fetchingBackup = true
                                    scope.launch {
                                        onFetchModels(ep, draft.backupCustomHeadersJson)
                                            .onSuccess { fetchedBackupModels = it }
                                            .onFailure { backupTest = AiChannelTestState(false, false, "拉取失败") }
                                        fetchingBackup = false
                                    }
                                }
                            }
                        } else null,
                        onTest = {
                            val ep = AiService().resolveEndpointFromSlot(draft.backupPresetId, draft.backupBaseUrl, draft.backupApiKey, draft.backupModel)
                            if (ep == null) {
                                backupTest = AiChannelTestState(false, false, "请填写 Base URL")
                            } else if (ep.apiKey.isBlank() && draft.backupPresetId != "ollama") {
                                backupTest = AiChannelTestState(false, false, "请先填入 Key")
                            } else if (onTestSingleEndpoint != null) {
                                backupTest = AiChannelTestState(null, true, "测试中…")
                                scope.launch {
                                    val (ok, msg) = onTestSingleEndpoint(ep, draft.backupCustomHeadersJson)
                                    backupTest = AiChannelTestState(ok, false, msg)
                                }
                            }
                        },
                        testButtonText = "测试备选",
                        isDark = isDark,
                        accent = accent,
                        groupLabelColor = groupLabelColor,
                        cardBg = cardBg,
                        cardBorder = cardBorder
                    )

                    AiDualStrategySelector(
                        strategy = draft.dualStrategy,
                        isDark = isDark,
                        accent = accent,
                        groupLabelColor = groupLabelColor,
                        cardBg = cardBg,
                        cardBorder = cardBorder,
                        onSelect = { draft = draft.copy(dualStrategy = it) }
                    )
                }
            }

            if (!testAllStatusText.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(12.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f))
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = testAllStatusText,
                        fontSize = 12.sp,
                        color = if (testAllStatusText.contains("成功") || testAllStatusText.contains("正常")) Color(0xFF10B981) else Color(0xFFF59E0B)
                    )
                }
            }
        }
    }
}

@Composable
private fun AiBuiltinChannelsInfoCard(
    isDark: Boolean,
    accent: Color,
    groupLabelColor: Color,
    cardBg: Color,
    cardBorder: Color
) {
    val primary = AiService.AI_BUILTIN.getOrNull(0)
    val backup = AiService.AI_BUILTIN.getOrNull(1)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(18.dp))
            .background(cardBg)
            .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "当前内置双通道",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1B2434)
            )
            Box(
                modifier = Modifier
                    .clip(Capsule())
                    .background(Color(0xFF10B981).copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text("免填 Key", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF10B981))
            }
        }
        Text(
            text = "已通过构建配置注入，开源正式版将自动隐藏此选项，改为让用户自行填入免费 API Key。",
            fontSize = 11.5.sp,
            color = groupLabelColor,
            lineHeight = 16.sp
        )
        if (primary != null) {
            AiBuiltinSlotRow("主", primary.name, primary.model, accent, isDark)
        }
        if (backup != null) {
            AiBuiltinSlotRow("备", backup.name, backup.model, Color(0xFF10B981), isDark)
        }
    }
}

@Composable
private fun AiBuiltinSlotRow(
    badge: String,
    providerName: String,
    model: String,
    badgeColor: Color,
    isDark: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(12.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedRectangle(7.dp))
                .background(badgeColor.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Text(badge, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = badgeColor)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = providerName,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) Color(0xFFEAF0FC) else Color(0xFF1D2536)
            )
            Text(
                text = model,
                fontSize = 11.5.sp,
                color = Color.Gray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AiChannelSlotCard(
    title: String,
    roleBadge: String?,
    presetId: String,
    baseUrl: String,
    apiKey: String,
    model: String,
    customHeadersJson: String,
    testState: AiChannelTestState,
    enabled: Boolean,
    showEnableToggle: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    showSwapButton: Boolean,
    onSwap: () -> Unit,
    expanded: Boolean,
    onToggleExpanded: (() -> Unit)?,
    initialAdvancedExpanded: Boolean,
    fetchedModels: List<String>,
    isFetchingModels: Boolean,
    onSelectPreset: (com.shuhui.reader.core.ai.AiPresetOption) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onFetchModels: (() -> Unit)?,
    onTest: () -> Unit,
    testButtonText: String,
    isDark: Boolean,
    accent: Color,
    groupLabelColor: Color,
    cardBg: Color,
    cardBorder: Color
) {
    val context = LocalContext.current
    var showKey by remember { mutableStateOf(false) }
    var advancedExpanded by remember(initialAdvancedExpanded) { mutableStateOf(initialAdvancedExpanded) }
    val activePreset = AiService.AI_CONFIGURABLE_PRESETS.firstOrNull { it.id == presetId }
    val quickModels = if (fetchedModels.isNotEmpty()) fetchedModels.take(12) else activePreset?.recommendedModels.orEmpty()

    val badgeColor = when (testState.ok) {
        true -> Color(0xFF10B981)
        false -> Color(0xFFEF4444)
        null -> if (testState.isTesting) accent else groupLabelColor
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(18.dp))
            .background(cardBg)
            .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 卡片标题行
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onToggleExpanded != null) Modifier.clickable { onToggleExpanded() } else Modifier),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (roleBadge != null) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedRectangle(6.dp))
                            .background(if (roleBadge == "主") accent.copy(alpha = 0.16f) else Color(0xFF10B981).copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = roleBadge,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (roleBadge == "主") accent else Color(0xFF10B981)
                        )
                    }
                }
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1B2434),
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(badgeColor.copy(alpha = 0.13f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = testState.label,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = badgeColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showSwapButton) {
                    Row(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                            .clickable { onSwap() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(Icons.Outlined.SwapVert, contentDescription = "主备互换", tint = accent, modifier = Modifier.size(13.dp))
                        Text("互换", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = accent)
                    }
                }
                if (showEnableToggle) {
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggleEnabled,
                        colors = shuHuiSwitchColors(),
                        modifier = Modifier.graphicsLayer { scaleX = 0.8f; scaleY = 0.8f }
                    )
                }
                if (onToggleExpanded != null) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = groupLabelColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (expanded && enabled) {
            // 预设平台胶囊
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                AiService.AI_CONFIGURABLE_PRESETS.forEach { preset ->
                    val sel = presetId == preset.id
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(
                                if (sel) accent
                                else (if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                            )
                            .clickable { onSelectPreset(preset) }
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = preset.name,
                            fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else if (isDark) Color(0xFFDCE6F7) else Color(0xFF243044),
                            maxLines = 1
                        )
                    }
                }
            }

            // API Key（带 获取 Key / 显隐 / 粘贴）
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (presetId == "ollama") "API Key（本地 Ollama 可留空）" else "API Key",
                        fontSize = 12.sp,
                        color = if (isDark) Color(0xFFB5C4DC) else Color(0xFF4F5D75)
                    )
                    val keyApplyUrl = activePreset?.keyApplyUrl
                    if (!keyApplyUrl.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .clip(Capsule())
                                .clickable {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(keyApplyUrl))
                                        context.startActivity(intent)
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text("获取 Key", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = accent)
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = accent, modifier = Modifier.size(11.dp))
                        }
                    }
                }
                AiSettingField(
                    label = "",
                    value = apiKey,
                    placeholder = when (presetId) {
                        "modelscope" -> "ms-..."
                        "zhipu" -> "xxx.xxx"
                        "ollama" -> "留空即可"
                        else -> "sk-..."
                    },
                    onValueChange = onApiKeyChange,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "显示或隐藏 Key",
                                tint = groupLabelColor,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedRectangle(8.dp))
                                    .clickable { showKey = !showKey }
                                    .padding(6.dp)
                            )
                            Icon(
                                imageVector = Icons.Outlined.ContentPaste,
                                contentDescription = "粘贴 Key",
                                tint = accent,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedRectangle(8.dp))
                                    .clickable {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                                        if (!clipText.isNullOrBlank()) onApiKeyChange(clipText)
                                    }
                                    .padding(6.dp)
                            )
                        }
                    }
                )
            }

            // 模型名称 + 推荐胶囊 + 拉取按钮
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("模型名称", fontSize = 12.sp, color = if (isDark) Color(0xFFB5C4DC) else Color(0xFF4F5D75))
                    if (onFetchModels != null) {
                        Row(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(accent.copy(alpha = 0.12f))
                                .clickable(enabled = !isFetchingModels) { onFetchModels() }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, tint = accent, modifier = Modifier.size(12.dp))
                            Text(if (isFetchingModels) "拉取中" else "拉取列表", fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = accent)
                        }
                    }
                }
                AiSettingField(
                    label = "",
                    value = model,
                    placeholder = activePreset?.defaultModel?.ifBlank { "输入模型名" } ?: "输入模型名",
                    onValueChange = onModelChange
                )
                if (quickModels.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        quickModels.forEach { mId ->
                            val sel = model == mId
                            Box(
                                modifier = Modifier
                                    .clip(Capsule())
                                    .background(
                                        if (sel) accent.copy(alpha = 0.16f)
                                        else (if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f))
                                    )
                                    .border(
                                        width = if (sel) 0.8.dp else 0.dp,
                                        color = if (sel) accent.copy(alpha = 0.5f) else Color.Transparent,
                                        shape = Capsule()
                                    )
                                    .clickable { onModelChange(mId) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = mId.substringAfterLast('/'),
                                    fontSize = 10.5.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (sel) accent else groupLabelColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 高级选项折叠（Base URL + Headers）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(10.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.025f))
                    .clickable { advancedExpanded = !advancedExpanded }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "高级选项（Base URL / 自定义 Headers）",
                    fontSize = 11.5.sp,
                    color = groupLabelColor
                )
                Icon(
                    imageVector = if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = groupLabelColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            if (advancedExpanded) {
                AiSettingField(
                    label = "Base URL（自动补全 /chat/completions）",
                    value = baseUrl,
                    placeholder = activePreset?.baseUrl?.ifBlank { "https://api.example.com/v1" } ?: "https://api.example.com/v1",
                    onValueChange = onBaseUrlChange
                )
                AiSettingField(
                    label = "自定义 Headers（可选 JSON）",
                    value = customHeadersJson,
                    placeholder = "{\"X-Title\":\"ShuHui\"}",
                    onValueChange = onHeadersChange
                )
            }

            // 独立测试按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                AiPillActionButton(
                    text = if (testState.isTesting) "测试中…" else testButtonText,
                    isPrimary = false,
                    onClick = { if (!testState.isTesting) onTest() }
                )
            }
        }
    }
}

@Composable
private fun AiDualStrategySelector(
    strategy: String,
    isDark: Boolean,
    accent: Color,
    groupLabelColor: Color,
    cardBg: Color,
    cardBorder: Color,
    onSelect: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(18.dp))
            .background(cardBg)
            .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("双通道策略", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AiStrategyOptionTile(
                modifier = Modifier.weight(1f),
                title = "故障切换 · 省额度",
                desc = "先主力，失败再切备选",
                selected = strategy != "hedged",
                isDark = isDark,
                accent = accent,
                onClick = { onSelect("failover") }
            )
            AiStrategyOptionTile(
                modifier = Modifier.weight(1f),
                title = "并发竞速 · 极速",
                desc = "主备同发，限流秒接管",
                selected = strategy == "hedged",
                isDark = isDark,
                accent = accent,
                onClick = { onSelect("hedged") }
            )
        }
    }
}

@Composable
private fun AiStrategyOptionTile(
    modifier: Modifier,
    title: String,
    desc: String,
    selected: Boolean,
    isDark: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedRectangle(13.dp))
            .background(
                if (selected) accent.copy(alpha = 0.13f)
                else (if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
            )
            .border(
                width = if (selected) 1.dp else 0.75.dp,
                color = if (selected) accent.copy(alpha = 0.55f) else Color.Transparent,
                shape = RoundedRectangle(13.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) accent else if (isDark) Color(0xFFEAF0FC) else Color(0xFF1D2536),
            maxLines = 1
        )
        Text(
            text = desc,
            fontSize = 10.5.sp,
            color = Color.Gray,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AiToggleSettingRow(
    title: String,
    desc: String,
    checked: Boolean,
    isDark: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1B2434)
            )
            Text(
                text = desc,
                fontSize = 11.5.sp,
                color = Color.Gray
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = shuHuiSwitchColors())
    }
}

@Composable
private fun AiCompactSubToggleRow(
    title: String,
    desc: String,
    checked: Boolean,
    isDark: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (isDark) Color(0xFFDCE6F7) else Color(0xFF283244)
            )
            Text(
                text = desc,
                fontSize = 11.sp,
                color = Color.Gray
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = shuHuiSwitchColors())
    }
}

@Composable
private fun AiSettingField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val isDark = LocalIsDarkGlass.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label.isNotBlank()) {
            Text(label, fontSize = 12.sp, color = if (isDark) Color(0xFFB5C4DC) else Color(0xFF4F5D75))
        }
        TextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, fontSize = 13.sp) },
            singleLine = true,
            visualTransformation = visualTransformation,
            trailingIcon = trailingContent,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f),
                unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f),
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(14.dp))
        )
    }
}

@Composable
private fun ChatBubbleItem(turn: ChatTurn, isDark: Boolean) {
    val isUser = turn.role == "user"
    val accent = LocalAppTheme.current.accent
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(RoundedRectangle(16.dp))
                .background(
                    if (isUser) accent
                    else {
                        if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
                    }
                )
                .padding(horizontal = 13.dp, vertical = 10.dp)
        ) {
            Text(
                text = turn.content,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = if (isUser) Color.White else if (isDark) Color(0xFFE8EFFA) else Color(0xFF1D2636)
            )
        }
    }
}

@Composable
private fun AiMiniZoomButton(label: String, onClick: () -> Unit) {
    val isDark = LocalIsDarkGlass.current
    Box(
        modifier = Modifier
            .clip(Capsule())
            .background(if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (isDark) Color(0xFFE0E8F8) else Color(0xFF222D40))
    }
}

@Composable
fun AiPillActionButton(
    text: String,
    isPrimary: Boolean,
    fillWidth: Boolean = false,
    onClick: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isPressed) 1.04f else 1f,
        animationSpec = BiliPaiGlassSprings.crisp(),
        label = "aiPillBloom"
    )
    Box(
        modifier = Modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(Capsule())
            .background(
                when {
                    isPrimary -> appTheme.accent.copy(alpha = if (isPressed) 0.88f else 0.96f)
                    isPressed -> if (isDark) Color.White.copy(alpha = 0.20f) else Color.Black.copy(alpha = 0.10f)
                    else -> if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.055f)
                }
            )
            .border(
                0.75.dp,
                if (isPrimary) Color.White.copy(alpha = 0.30f)
                else (if (isDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.08f)),
                Capsule()
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics?.perform(HapticKind.TAP)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            color = if (isPrimary) Color.White else if (isDark) Color(0xFFE4ECF8) else Color(0xFF1E2738)
        )
    }
}

/**
 * 本地离线翻译开关卡片（Hy-MT3 1.8B）：
 * - 关闭时零存储占用，保持云端翻译；
 * - 开启时一键自动下载、SHA-256 校验并加载；
 * - 关闭开关立即卸载并删除模型文件释放约 1.26 GB 空间。
 */
@Composable
fun OfflineTranslateSwitchCard(
    enabled: Boolean,
    state: OfflineTranslateUiState,
    onToggle: (Boolean) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onCancelDownload: () -> Unit = {}
) {
    val isDark = LocalIsDarkGlass.current
    val cardShape = RoundedRectangle(16.dp)
    val accent = LocalAppTheme.current.accent
    var confirmDownloadDialog by remember { mutableStateOf(false) }

    if (confirmDownloadDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDownloadDialog = false },
            title = { Text("下载离线翻译模型") },
            text = {
                Text(
                    "预计下载 Hy-MT3 1.8B（Q4_K_M）约 1.26 GB。\n\n" +
                        "• 支持断点续传，可随时取消保留进度\n" +
                        "• 建议在 Wi-Fi 下下载\n" +
                        "• 随时可在设置中一键删除释放空间"
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmDownloadDialog = false
                        onToggle(true)
                    }
                ) { Text("开始下载", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmDownloadDialog = false }) {
                    Text("暂不")
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
            .border(0.8.dp, if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f), cardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "本地离线翻译（Hy-MT3）",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
                )
                Text(
                    text = when {
                        !enabled && state.downloadedBytes > 0L ->
                            "已下载 ${"%.0f".format(state.downloadedBytes / (1024f * 1024f))} MB · 预计共 1.26 GB，开启可断点续传"
                        !enabled -> "预计下载约 1.26 GB（支持断点续传）· 关闭零占用"
                        state.stage == OfflineModelStage.READY -> "已安装并加载 · 划词/选段完全离线、数据不出设备"
                        state.stage == OfflineModelStage.DOWNLOADING -> "下载中 · 支持断点续传"
                        state.stage == OfflineModelStage.VERIFYING -> "正在执行 SHA-256 完整性校验…"
                        state.stage == OfflineModelStage.LOADING -> "正在加载本地推理引擎到内存…"
                        state.stage == OfflineModelStage.ERROR -> "已暂停/出错，点击可断点续传或关闭释放空间"
                        else -> "正在准备本地离线模型（约 1.26 GB）…"
                    },
                    fontSize = 11.5.sp,
                    color = if (state.stage == OfflineModelStage.READY && enabled) Color(0xFF10B981)
                    else if (state.stage == OfflineModelStage.ERROR && enabled) Color(0xFFEF4444)
                    else Color.Gray
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = { target ->
                    if (target && state.stage != OfflineModelStage.READY) {
                        confirmDownloadDialog = true
                    } else {
                        onToggle(target)
                    }
                },
                colors = shuHuiSwitchColors()
            )
        }

        if (enabled) {
            when (state.stage) {
                OfflineModelStage.DOWNLOADING -> {
                    val dlMb = state.downloadedBytes / (1024f * 1024f)
                    val totalMb = state.totalBytes / (1024f * 1024f)
                    val speedMb = state.speedBytesPerSec / (1024f * 1024f)
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(Capsule()),
                        color = accent,
                        trackColor = accent.copy(alpha = if (isDark) 0.20f else 0.14f)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${(state.progress * 100).toInt()}% · ${"%.0f".format(dlMb)} / ${"%.0f".format(totalMb)} MB" +
                                if (speedMb > 0.05f) " · ${"%.1f".format(speedMb)} MB/s" else "",
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                        Text(
                            text = "取消下载",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFEF4444),
                            modifier = Modifier
                                .clip(Capsule())
                                .clickable(onClick = onCancelDownload)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                OfflineModelStage.VERIFYING, OfflineModelStage.LOADING -> {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(Capsule()),
                        color = accent
                    )
                }
                OfflineModelStage.READY -> {
                    val gb = state.modelDiskBytes / (1024f * 1024f * 1024f)
                    Text(
                        text = "模型大小 ${"%.2f".format(gb)} GB · 关闭上方开关可立即删除模型并释放空间",
                        fontSize = 11.sp,
                        color = if (isDark) Color(0xFF93A3BE) else Color(0xFF5D6A80)
                    )
                }
                OfflineModelStage.ERROR, OfflineModelStage.OFF -> {
                    if (state.stage == OfflineModelStage.ERROR) {
                        Text(
                            text = state.errorMessage ?: "下载或加载出错",
                            fontSize = 11.5.sp,
                            color = Color(0xFFEF4444)
                        )
                    }
                    AiPillActionButton(
                        text = if (state.downloadedBytes > 0L) "继续下载（断点续传）" else "开始下载（约 1.26 GB）",
                        isPrimary = true,
                        onClick = onRetry
                    )
                }
            }
        }
    }
}

/**
 * Sherpa-ONNX（Apache-2.0）按需离线高品质听书模型开关卡片
 */
@Composable
fun OfflineTtsSwitchCard(
    enabled: Boolean,
    state: com.shuhui.reader.core.tts.OfflineTtsUiState,
    selectedSpeakerId: Int = com.shuhui.reader.core.tts.SherpaOnnxTtsManager.DEFAULT_SPEAKER_ID,
    onSelectSpeakerId: (Int) -> Unit = {},
    onToggle: (Boolean) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onCancelDownload: () -> Unit = {}
) {
    val isDark = LocalIsDarkGlass.current
    val cardShape = RoundedRectangle(16.dp)
    val accent = LocalAppTheme.current.accent
    var confirmDownloadDialog by remember { mutableStateOf(false) }

    if (confirmDownloadDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDownloadDialog = false },
            title = { Text("下载离线语音模型") },
            text = {
                Text(
                    "预计下载 Sherpa-ONNX Kokoro v1.0 多音色模型约 163 MB。\n\n" +
                        "• 内置 8 个中文男女声（4 女 + 4 男）\n" +
                        "• 支持按文件断点续传，可随时取消保留进度\n" +
                        "• 随时可在「模型与缓存管理」中清理"
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmDownloadDialog = false
                        onToggle(true)
                    }
                ) { Text("开始下载", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmDownloadDialog = false }) {
                    Text("暂不")
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
            .border(0.8.dp, if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f), cardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "离线高品质听书（Kokoro）",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
                )
                Text(
                    text = when {
                        !enabled && state.downloadedBytes > 0L ->
                            "已下载 ${"%.1f".format(state.downloadedBytes / (1024f * 1024f))} MB · 共约 163 MB，开启可断点续传"
                        !enabled -> "预计下载约 163 MB（支持断点续传）· 关闭零占用"
                        state.stage == OfflineModelStage.READY -> "已就绪 · Kokoro 多音色（4 女声 + 4 男声），完全离线"
                        state.stage == OfflineModelStage.DOWNLOADING -> "下载中（约 163 MB）· 断点续传"
                        state.stage == OfflineModelStage.VERIFYING -> "正在校验语音模型完整性…"
                        state.stage == OfflineModelStage.LOADING -> "正在加载离线语音引擎…"
                        state.stage == OfflineModelStage.ERROR -> "已暂停/出错，点击可断点续传或关闭释放空间"
                        else -> "正在准备离线语音模型（约 163 MB）…"
                    },
                    fontSize = 11.5.sp,
                    color = if (state.stage == OfflineModelStage.READY && enabled) Color(0xFF10B981)
                    else if (state.stage == OfflineModelStage.ERROR && enabled) Color(0xFFEF4444)
                    else Color.Gray
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = { target ->
                    if (target && state.stage != OfflineModelStage.READY) {
                        confirmDownloadDialog = true
                    } else {
                        onToggle(target)
                    }
                },
                colors = shuHuiSwitchColors()
            )
        }

        if (enabled) {
            when (state.stage) {
                OfflineModelStage.DOWNLOADING -> {
                    val dlMb = state.downloadedBytes / (1024f * 1024f)
                    val totalMb = state.totalBytes / (1024f * 1024f)
                    val speedMb = state.speedBytesPerSec / (1024f * 1024f)
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(Capsule()),
                        color = accent,
                        trackColor = accent.copy(alpha = if (isDark) 0.20f else 0.14f)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${(state.progress * 100).toInt()}% · ${"%.1f".format(dlMb)} / ${"%.1f".format(totalMb)} MB" +
                                if (speedMb > 0.05f) " · ${"%.1f".format(speedMb)} MB/s" else "",
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                        Text(
                            text = "取消下载",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFEF4444),
                            modifier = Modifier
                                .clip(Capsule())
                                .clickable(onClick = onCancelDownload)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                OfflineModelStage.VERIFYING, OfflineModelStage.LOADING -> {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(Capsule()),
                        color = accent
                    )
                }
                OfflineModelStage.READY -> {
                    val mb = state.modelDiskBytes / (1024f * 1024f)
                    Text(
                        text = "模型大小 ${"%.1f".format(mb)} MB · 4 线程预合成流水线 · 点击切换音色",
                        fontSize = 11.sp,
                        color = if (isDark) Color(0xFF93A3BE) else Color(0xFF5D6A80)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        com.shuhui.reader.core.tts.SherpaOnnxTtsManager.CHINESE_VOICES.forEach { voice ->
                            val isSelected = selectedSpeakerId == voice.sid
                            Box(
                                modifier = Modifier
                                    .clip(Capsule())
                                    .background(
                                        if (isSelected) accent
                                        else if (isDark) Color.White.copy(alpha = 0.08f)
                                        else Color.Black.copy(alpha = 0.055f)
                                    )
                                    .clickable { onSelectSpeakerId(voice.sid) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "${voice.label} · ${voice.genderTag}",
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) Color.White
                                    else if (isDark) Color(0xFFE4ECFA)
                                    else Color(0xFF283246),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                OfflineModelStage.ERROR, OfflineModelStage.OFF -> {
                    if (state.stage == OfflineModelStage.ERROR) {
                        Text(
                            text = state.errorMessage ?: "下载或加载出错",
                            fontSize = 11.5.sp,
                            color = Color(0xFFEF4444)
                        )
                    }
                    AiPillActionButton(
                        text = if (state.downloadedBytes > 0L) "继续下载（断点续传）" else "开始下载（约 163 MB）",
                        isPrimary = true,
                        onClick = onRetry
                    )
                }
            }
        }
    }
}

/**
 * 阅读器划词 / 选段翻译面板：支持本地离线 Hy-MT3 1.8B 与云端双通道无缝切换
 */
@Composable
fun TranslateBottomSheet(
    visible: Boolean,
    sourceText: String,
    targetLang: String,
    resultText: String,
    engineLabel: String,
    isLoading: Boolean,
    errorMessage: String?,
    offlineEnabled: Boolean,
    onTranslate: (source: String, targetLang: String, forceCloud: Boolean) -> Unit,
    onShowToast: (String, ToastLevel) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val haptics = LocalHapticEngine.current
    var editableSource by remember(sourceText, visible) { mutableStateOf(sourceText) }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "划词 / 选段翻译",
        subtitle = engineLabel.ifBlank {
            if (offlineEnabled) "本地离线 · Hy-MT3 1.8B（数据不出设备）" else "云端翻译 · 书荟双通道 AI"
        },
        onDismiss = onDismiss,
        headerTrailing = {
            if (resultText.isNotBlank()) {
                GlassIslandIconButton(
                    icon = Icons.Outlined.ContentCopy,
                    contentDescription = "复制译文",
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("书荟译文", resultText))
                        haptics?.perform(HapticKind.TAP)
                        onShowToast("已复制译文", ToastLevel.SUCCESS)
                    }
                )
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 目标语言切换胶囊（兼容 ISO 代码如 zh/en 与展示名，确保当前语言高亮准确）
            val normalizedTargetLang = remember(targetLang) {
                when (targetLang.trim().lowercase()) {
                    "zh", "zh-cn", "zh_cn", "中文", "简体中文" -> "简体中文"
                    "en", "en-us", "english" -> "English"
                    "ja", "jp", "日本語" -> "日本語"
                    "ko", "kr", "한국어" -> "한국어"
                    "fr", "français", "french" -> "Français"
                    else -> targetLang
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("简体中文", "English", "日本語", "한국어", "Français").forEach { lang ->
                    val sel = normalizedTargetLang == lang
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(
                                if (sel) accent
                                else (if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                            )
                            .clickable {
                                haptics?.perform(HapticKind.TICK)
                                onTranslate(editableSource, lang, false)
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = lang,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF2A3548)
                        )
                    }
                }
            }

            // 原文可编辑裁选区（方便从整段中精准划留单词或短句再次翻译）
            TextField(
                value = editableSource,
                onValueChange = { editableSource = it },
                label = { Text("待翻译文本（可删改保留单个词句）", fontSize = 11.5.sp) },
                minLines = 2,
                maxLines = 5,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f),
                    unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
            )

            AiPillActionButton(
                text = if (offlineEnabled) "本地离线翻译" else "云端翻译",
                isPrimary = true,
                fillWidth = true,
                onClick = { onTranslate(editableSource, targetLang, false) }
            )

            if (isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                        sizeDp = 30.dp,
                        pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (offlineEnabled) "小荟本地翻译中…" else "小荟正在帮你翻译…",
                        fontSize = 13.sp,
                        color = Color.Gray
                    )
                }
            } else if (!errorMessage.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(14.dp))
                        .background(Color(0xFFEF4444).copy(alpha = 0.12f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(errorMessage, fontSize = 12.5.sp, color = Color(0xFFEF4444))
                    if (offlineEnabled) {
                        AiPillActionButton(
                            text = "临时改用云端翻译",
                            isPrimary = false,
                            onClick = { onTranslate(editableSource, targetLang, true) }
                        )
                    }
                }
            } else if (resultText.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(16.dp))
                        .background(accent.copy(alpha = if (isDark) 0.16f else 0.085f))
                        .border(
                            0.75.dp,
                            accent.copy(alpha = if (isDark) 0.28f else 0.18f),
                            RoundedRectangle(16.dp)
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "译文结果",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppTheme.current.accent
                    )
                    Text(
                        text = resultText,
                        fontSize = 15.sp,
                        lineHeight = 23.sp,
                        color = if (isDark) Color(0xFFF3F7FF) else Color(0xFF172030)
                    )
                }
            }
        }
    }
}

/**
 * 「我自己的」读后感 / 短评草稿弹层（基于本人划线 + 已读摘要生成，可一键复制）
 */
@Composable
fun BookReviewDraftSheet(
    visible: Boolean,
    bookTitle: String,
    usedHighlightCount: Int,
    isLoading: Boolean,
    draftText: String,
    errorText: String?,
    onShowToast: (String, ToastLevel) -> Unit,
    onRefresh: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    LiquidGlassBottomSheet(
        visible = visible,
        title = "我的读后感草稿",
        subtitle = "《$bookTitle》· 已参考 $usedHighlightCount 条划线",
        fullHeightFraction = 0.68f,
        headerTrailing = if (onRefresh != null && !isLoading) {
            {
                GlassIslandIconButton(
                    icon = Icons.Outlined.Refresh,
                    contentDescription = "重新生成草稿",
                    tint = accent,
                    onClick = onRefresh
                )
            }
        } else null,
        onDismiss = onDismiss,
        bottomBar = if (draftText.isNotBlank()) {
            {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        AiPillActionButton("复制草稿", isPrimary = true, fillWidth = true) {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("读后感草稿", draftText))
                            onShowToast("已复制读后感草稿", ToastLevel.SUCCESS)
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        AiPillActionButton("分享", isPrimary = false, fillWidth = true) {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "《$bookTitle》读后感")
                                putExtra(Intent.EXTRA_TEXT, draftText)
                            }
                            runCatching { context.startActivity(Intent.createChooser(send, "分享读后感")) }
                        }
                    }
                }
            }
        } else null
    ) {
        when {
            isLoading -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("正在把你的划线与思考串联成随笔…", fontSize = 13.sp, color = Color.Gray)
                }
            }
            !errorText.isNullOrBlank() -> Text(errorText, fontSize = 13.sp, color = Color(0xFFDC2626))
            draftText.isNotBlank() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(18.dp))
                        .background(accent.copy(alpha = if (isDark) 0.14f else 0.08f))
                        .border(0.8.dp, accent.copy(alpha = if (isDark) 0.28f else 0.20f), RoundedRectangle(18.dp))
                        .padding(16.dp)
                ) {
                    Text(
                        text = draftText,
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1F1A16)
                    )
                }
            }
        }
    }
}

/**
 * 划线变复习闪卡弹层（点卡片正反面翻转：提问 ↔ 解答 + 原文）
 */
@Composable
fun FlashcardReviewSheet(
    visible: Boolean,
    bookTitle: String,
    isLoading: Boolean,
    card: FlashcardItem?,
    isFlipped: Boolean,
    errorText: String?,
    onFlip: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    LiquidGlassBottomSheet(
        visible = visible,
        title = "划线复习闪卡",
        subtitle = "《$bookTitle》· 点击卡片翻转",
        fullHeightFraction = 0.58f,
        onDismiss = onDismiss,
        bottomBar = if (card != null && !isLoading) {
            {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        AiPillActionButton(
                            text = if (isFlipped) "切回问题" else "查看答案",
                            isPrimary = false,
                            fillWidth = true,
                            onClick = onFlip
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        AiPillActionButton(
                            text = "记住了",
                            isPrimary = true,
                            fillWidth = true,
                            onClick = onDismiss
                        )
                    }
                }
            }
        } else null
    ) {
        when {
            isLoading -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("正在把这段划线变成复习闪卡…", fontSize = 13.sp, color = Color.Gray)
                }
            }
            !errorText.isNullOrBlank() -> Text(errorText, fontSize = 13.sp, color = Color(0xFFDC2626))
            card != null -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(22.dp))
                        .background(
                            if (isFlipped) accent.copy(alpha = if (isDark) 0.18f else 0.10f)
                            else if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f)
                        )
                        .border(1.dp, accent.copy(alpha = if (isFlipped) 0.45f else 0.22f), RoundedRectangle(22.dp))
                        .clickable(onClick = onFlip)
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isFlipped) "答案" else "提问 · 点击翻面",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier
                            .clip(Capsule())
                            .background(accent.copy(alpha = if (isDark) 0.20f else 0.11f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                    Text(
                        text = if (isFlipped) card.answer else card.question,
                        fontSize = if (isFlipped) 14.5.sp else 16.sp,
                        lineHeight = 23.sp,
                        fontWeight = if (isFlipped) FontWeight.Normal else FontWeight.SemiBold,
                        color = if (isDark) Color(0xFFF3F7FF) else Color(0xFF1E1A16)
                    )
                    if (isFlipped && card.quote.isNotBlank()) {
                        Text(
                            text = "原文：「${card.quote}」",
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = Color.Gray
                        )
                    }
                    Text(
                        text = if (isFlipped) "轻点卡片切回问题" else "先想一想，再轻点翻看答案",
                        fontSize = 11.sp,
                        color = accent.copy(alpha = 0.72f)
                    )
                }
            }
        }
    }
}


private fun formatStorageBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024f
    val mb = kb / 1024f
    val gb = mb / 1024f
    return when {
        gb >= 1f -> "${"%.2f".format(gb)} GB"
        mb >= 1f -> "${"%.1f".format(mb)} MB"
        else -> "${"%.1f".format(kb.coerceAtLeast(0.1f))} KB"
    }
}

/**
 * 统一设置中心「模型与缓存管理」卡片：展示已下载模型和各类缓存占用，支持分项一键清理
 */
@Composable
fun ModelAndCacheStorageCard(
    offlineTranslateBytes: Long,
    offlineTtsBytes: Long,
    aiCacheBytes: Long,
    aiCacheBookCount: Int,
    bilingualTempBytes: Long,
    onClearOfflineTranslate: () -> Unit,
    onClearOfflineTts: () -> Unit,
    onClearAiCache: () -> Unit,
    onClearBilingualTemp: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val cardShape = RoundedRectangle(18.dp)
    val totalBytes = offlineTranslateBytes + offlineTtsBytes + aiCacheBytes + bilingualTempBytes

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
            .border(0.75.dp, if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f), cardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Storage, null, tint = accent, modifier = Modifier.size(16.dp))
                Text(
                    text = "模型与缓存管理",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
                )
            }
            Text(
                text = "共 ${formatStorageBytes(totalBytes)}",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
        }

        StorageCleanupRow(
            title = "离线翻译模型（Hy-MT3）",
            subtitle = if (offlineTranslateBytes > 0L) "占用 ${formatStorageBytes(offlineTranslateBytes)}（含未完成下载）" else "未下载",
            canClear = offlineTranslateBytes > 0L,
            isDark = isDark,
            onClear = onClearOfflineTranslate
        )
        StorageCleanupRow(
            title = "离线听书语音包（Kokoro）",
            subtitle = if (offlineTtsBytes > 0L) "占用 ${formatStorageBytes(offlineTtsBytes)}（含未完成下载）" else "未下载",
            canClear = offlineTtsBytes > 0L,
            isDark = isDark,
            onClear = onClearOfflineTts
        )
        StorageCleanupRow(
            title = "AI 梳理与段落精读缓存",
            subtitle = if (aiCacheBytes > 0L) "已归档 $aiCacheBookCount 本书 · ${formatStorageBytes(aiCacheBytes)}" else "暂无缓存",
            canClear = aiCacheBytes > 0L,
            isDark = isDark,
            onClear = onClearAiCache
        )
        StorageCleanupRow(
            title = "双语译文与临时导入缓存",
            subtitle = if (bilingualTempBytes > 0L) "占用 ${formatStorageBytes(bilingualTempBytes)}" else "暂无缓存",
            canClear = bilingualTempBytes > 0L,
            isDark = isDark,
            onClear = onClearBilingualTemp
        )
    }
}

@Composable
private fun StorageCleanupRow(
    title: String,
    subtitle: String,
    canClear: Boolean,
    isDark: Boolean,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(12.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.025f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (isDark) Color(0xFFE6EEF9) else Color(0xFF1F2736)
            )
            Text(text = subtitle, fontSize = 11.sp, color = Color.Gray)
        }
        Text(
            text = "清理",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (canClear) Color(0xFFEF4444) else Color.Gray.copy(alpha = 0.5f),
            modifier = Modifier
                .clip(Capsule())
                .background(if (canClear) Color(0xFFEF4444).copy(alpha = if (isDark) 0.16f else 0.09f) else Color.Transparent)
                .clickable(enabled = canClear, onClick = onClear)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * 书架 / 统计页唤起的「跨书问问」弹窗（单输入框零割裂、内联书名可点、段级溯源直跳、书架动态示范与历史提问）
 */
@Composable
fun CrossBookAskBottomSheet(
    visible: Boolean,
    books: List<BookItem>,
    query: String,
    isLoading: Boolean,
    answer: String,
    matchedTitles: List<String>,
    error: String?,
    onAsk: (String) -> Unit,
    onClear: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onDismiss: () -> Unit,
    scope: com.shuhui.reader.core.store.CrossBookSearchScope = com.shuhui.reader.core.store.CrossBookSearchScope.READ_AND_NOTES,
    stageHint: String = "",
    history: List<ChatTurn> = emptyList(),
    streamingAnswer: String = "",
    matchedHits: List<com.shuhui.reader.core.store.CrossBookHit> = emptyList(),
    recentQueries: List<String> = emptyList(),
    onChangeScope: (com.shuhui.reader.core.store.CrossBookSearchScope) -> Unit = {},
    onFollowUp: (String) -> Unit = {},
    onOpenBookAtLocation: (BookItem, Int, Int) -> Unit = { bk, _, _ -> onOpenBook(bk) },
    onExportMarkdown: () -> String = { answer },
    onShowToast: (String, ToastLevel) -> Unit = { _, _ -> }
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val context = LocalContext.current
    val titleColor = if (isDark) Color(0xFFE5EDF9) else Color(0xFF222A3A)
    val subColor = if (isDark) Color(0xFF93A3BE) else Color(0xFF647084)
    val cardBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)

    var input by remember(visible) { mutableStateOf(query) }
    var followUpInput by remember(visible) { mutableStateOf("") }
    var showAllHits by remember(query, visible) { mutableStateOf(false) }

    val effectiveHistory = remember(history, answer, query) {
        if (history.isNotEmpty()) history
        else if (answer.isNotBlank()) listOfNotNull(
            query.takeIf { it.isNotBlank() }?.let { ChatTurn("user", it) },
            ChatTurn("assistant", answer)
        )
        else emptyList()
    }
    val hasConversation = effectiveHistory.isNotEmpty() || streamingAnswer.isNotBlank() || isLoading

    // 基于用户书架真实书目动态构造示范问题，让普通读者一眼知道怎么问
    val dynamicSuggestions = remember(books) {
        val sortedBooks = books.sortedByDescending { it.lastReadAt }
        buildList {
            if (sortedBooks.size >= 2) {
                val b1 = sortedBooks[0].title.take(10)
                val b2 = sortedBooks[1].title.take(10)
                add("对比《$b1》和《$b2》的核心观点")
                add("《$b1》和《$b2》里有哪些呼应的地方？")
            } else if (sortedBooks.size == 1) {
                val b1 = sortedBooks[0].title.take(12)
                add("《$b1》里最值得记住的观点是什么？")
            }
            add("书架里的书怎么看待孤独和独处？")
            add("哪些段落写到了选择与代价？")
            add("有哪些关于自我成长的金句？")
        }.distinct().take(4)
    }

    val clickableBookTitles = remember(books, matchedTitles, matchedHits) {
        (books.map { it.title } + matchedTitles + matchedHits.map { it.bookTitle })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun jumpToBookByTitle(rawTitle: String) {
        val clean = rawTitle.trim()
        val matchedHit = matchedHits.firstOrNull {
            it.bookTitle.equals(clean, ignoreCase = true) ||
                it.bookTitle.contains(clean, ignoreCase = true) ||
                clean.contains(it.bookTitle, ignoreCase = true)
        }
        val targetBook = (matchedHit?.let { h -> books.firstOrNull { it.id == h.bookId } })
            ?: books.firstOrNull { it.title.equals(clean, ignoreCase = true) }
            ?: books.firstOrNull { it.title.contains(clean, ignoreCase = true) || clean.contains(it.title, ignoreCase = true) }
        if (targetBook != null) {
            onDismiss()
            if (matchedHit != null) {
                onOpenBookAtLocation(targetBook, matchedHit.chapterIndex, matchedHit.paragraphIndex)
            } else {
                onOpenBook(targetBook)
            }
        }
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "跨书问问",
        subtitle = "翻找你的书架与笔记，把灵感串起来",
        onDismiss = onDismiss,
        fullHeightFraction = 0.86f,
        headerTrailing = {
            com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                sizeDp = 30.dp,
                pose = if (isLoading) com.shuhui.reader.ui.discover.ShuhuiMascotPose.SEARCH
                else com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
            )
            if (hasConversation && !isLoading) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "复制 Markdown 笔记",
                    tint = accent,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(Capsule())
                        .clickable {
                            val md = onExportMarkdown().ifBlank { answer }
                            if (md.isNotBlank()) {
                                runCatching {
                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                        as? android.content.ClipboardManager
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("书荟跨书笔记", md))
                                }
                                onShowToast("已复制跨书串联笔记（含原文出处）", ToastLevel.SUCCESS)
                            }
                        }
                        .padding(5.dp)
                )
            }
            if (hasConversation || !error.isNullOrBlank()) {
                Text(
                    text = "新问题",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = accent,
                    modifier = Modifier
                        .clip(Capsule())
                        .background(accent.copy(alpha = if (isDark) 0.14f else 0.08f))
                        .clickable {
                            input = ""
                            followUpInput = ""
                            onClear()
                        }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        },
        bottomBar = if (hasConversation) {
            {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!isLoading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("把观点整理成对比要点", "哪本书最值得我现在重读？", "给我一句可落地的启发").forEach { qHint ->
                                Text(
                                    text = qHint,
                                    fontSize = 11.sp,
                                    color = accent,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(accent.copy(alpha = if (isDark) 0.14f else 0.08f))
                                        .clickable { onFollowUp(qHint) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextField(
                            value = followUpInput,
                            onValueChange = { followUpInput = it },
                            placeholder = { Text("继续追问这几本书的观点…", fontSize = 12.5.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    val q = followUpInput.trim()
                                    if (!isLoading && q.isNotEmpty()) {
                                        followUpInput = ""
                                        onFollowUp(q)
                                    }
                                }
                            ),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = cardBg,
                                unfocusedContainerColor = cardBg,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = titleColor,
                                unfocusedTextColor = titleColor
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(Capsule())
                        )
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(accent)
                                .clickable(enabled = !isLoading && followUpInput.isNotBlank()) {
                                    val q = followUpInput.trim()
                                    followUpInput = ""
                                    onFollowUp(q)
                                }
                                .padding(horizontal = 15.dp, vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isLoading) "…" else "追问",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        } else null
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 1. 单输入框体验：空态在顶部提问；进入对话后顶部收起为极简主题行，把唯一输入框留给底部追问
            if (!hasConversation) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("直接整句问，如：这些书怎么看孤独与自由？", fontSize = 12.5.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                val q = input.trim()
                                if (!isLoading && q.isNotEmpty()) onAsk(q)
                            }
                        ),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = cardBg,
                            unfocusedContainerColor = cardBg,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = titleColor,
                            unfocusedTextColor = titleColor
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                    )
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(accent)
                            .clickable(enabled = !isLoading && input.isNotBlank()) { onAsk(input.trim()) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "问小荟",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }
            } else if (query.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(13.dp))
                        .background(cardBg)
                        .border(0.65.dp, cardBorder, RoundedRectangle(13.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "问",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(Capsule())
                            .background(accent)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = query,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 2. 极简三态范围分段（已读+笔记防剧透 / 全书架正文 / 仅划线笔记）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(cardBg)
                    .border(0.7.dp, cardBorder, Capsule())
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                com.shuhui.reader.core.store.CrossBookSearchScope.entries.forEach { itemScope ->
                    val selected = scope == itemScope
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(if (selected) accent else Color.Transparent)
                            .clickable(enabled = !isLoading) { onChangeScope(itemScope) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = itemScope.label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) Color.White else subColor,
                            maxLines = 1
                        )
                    }
                }
            }

            // 3. 空态：温和书架状态提示 + 动态书架示范提问 + 最近问过
            if (!hasConversation && error.isNullOrBlank()) {
                if (books.size <= 1) {
                    Text(
                        text = if (books.isEmpty()) "书架里还没有藏书，先导入几本书再来跨书串联吧"
                        else "当前书架有 1 本书，可帮你深搜本书正文与笔记；满 2 本即可跨书对比",
                        fontSize = 11.5.sp,
                        color = subColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(12.dp))
                            .background(cardBg)
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("试试这样问书架", fontSize = 11.5.sp, color = subColor)
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        dynamicSuggestions.forEach { sample ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(13.dp))
                                    .background(accent.copy(alpha = if (isDark) 0.13f else 0.07f))
                                    .border(0.65.dp, accent.copy(alpha = if (isDark) 0.22f else 0.14f), RoundedRectangle(13.dp))
                                    .clickable {
                                        input = sample
                                        onAsk(sample)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = sample,
                                    fontSize = 12.5.sp,
                                    color = titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                if (recentQueries.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("最近问过", fontSize = 11.5.sp, color = subColor)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            recentQueries.take(4).forEach { oldQ ->
                                Text(
                                    text = oldQ,
                                    fontSize = 11.5.sp,
                                    color = subColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(cardBg)
                                        .border(0.65.dp, cardBorder, Capsule())
                                        .clickable {
                                            input = oldQ
                                            onAsk(oldQ)
                                        }
                                        .padding(horizontal = 11.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 4. 实时检索/推理阶段提示
            if (isLoading && stageHint.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    modifier = Modifier.padding(vertical = 2.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = accent)
                    Text(stageHint, fontSize = 12.sp, color = subColor)
                }
            }

            if (!error.isNullOrBlank()) {
                Text(text = error, fontSize = 12.5.sp, color = Color(0xFFDC2626))
            }

            // 5. 多轮跨书问答内容流（正文内联《书名》高亮可点击直达对应书籍与段落）
            if (effectiveHistory.isNotEmpty() || streamingAnswer.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    effectiveHistory.forEachIndexed { idx, turn ->
                        if (turn.role == "user") {
                            if (idx > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    Text(
                                        text = turn.content,
                                        fontSize = 12.5.sp,
                                        color = Color.White,
                                        modifier = Modifier
                                            .clip(RoundedRectangle(14.dp))
                                            .background(accent)
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(16.dp))
                                    .background(cardBg)
                                    .border(0.7.dp, cardBorder, RoundedRectangle(16.dp))
                                    .padding(14.dp)
                            ) {
                                CrossBookLinkedAnswerText(
                                    text = turn.content,
                                    accent = accent,
                                    textColor = titleColor,
                                    clickableBookTitles = clickableBookTitles,
                                    onClickBookTitle = ::jumpToBookByTitle
                                )
                            }
                        }
                    }

                    if (streamingAnswer.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(16.dp))
                                .background(cardBg)
                                .border(0.7.dp, accent.copy(alpha = 0.28f), RoundedRectangle(16.dp))
                                .padding(14.dp)
                        ) {
                            CrossBookLinkedAnswerText(
                                text = streamingAnswer,
                                accent = accent,
                                textColor = titleColor,
                                clickableBookTitles = clickableBookTitles,
                                onClickBookTitle = ::jumpToBookByTitle
                            )
                        }
                    }
                }
            }

            // 6. 可点击溯源直跳段落列表（命中片段优先；无详细片段时回退书名胶囊）
            if (matchedHits.isNotEmpty()) {
                val visibleHits = if (showAllHits) matchedHits else matchedHits.take(3)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "原文与笔记出处 · ${matchedTitles.size} 本书 ${matchedHits.size} 处（点击直达）",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = subColor
                        )
                        if (matchedHits.size > 3) {
                            Text(
                                text = if (showAllHits) "收起" else "展开全部",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                                modifier = Modifier.clickable { showAllHits = !showAllHits }
                            )
                        }
                    }
                    visibleHits.forEach { hit ->
                        val targetBook = books.firstOrNull { it.id == hit.bookId }
                            ?: books.firstOrNull { it.title == hit.bookTitle }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(13.dp))
                                .background(cardBg)
                                .border(0.65.dp, cardBorder, RoundedRectangle(13.dp))
                                .clickable(enabled = targetBook != null) {
                                    targetBook?.let {
                                        onDismiss()
                                        onOpenBookAtLocation(it, hit.chapterIndex, hit.paragraphIndex)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = "《${hit.bookTitle}》",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = hit.chapterTitle,
                                        fontSize = 11.sp,
                                        color = subColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                Text(
                                    text = hit.sourceBadge,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = accent,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(accent.copy(alpha = if (isDark) 0.16f else 0.09f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = hit.snippet,
                                fontSize = 11.5.sp,
                                lineHeight = 16.5.sp,
                                color = titleColor.copy(alpha = 0.85f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else if (matchedTitles.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    matchedTitles.forEach { t ->
                        val bk = books.firstOrNull { it.title == t }
                        Text(
                            text = "《$t》",
                            fontSize = 11.5.sp,
                            color = accent,
                            modifier = Modifier
                                .clip(Capsule())
                                .background(accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                                .clickable(enabled = bk != null) {
                                    bk?.let {
                                        onDismiss()
                                        onOpenBook(it)
                                    }
                                }
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CrossBookLinkedAnswerText(
    text: String,
    accent: Color,
    textColor: Color,
    clickableBookTitles: Set<String>,
    onClickBookTitle: (String) -> Unit
) {
    val annotated = remember(text, accent, clickableBookTitles) {
        buildAnnotatedString {
            val regex = Regex("""《([^《》\n]{1,32})》""")
            var lastIdx = 0
            for (m in regex.findAll(text)) {
                if (m.range.first > lastIdx) {
                    append(text.substring(lastIdx, m.range.first))
                }
                val bookTitle = m.groupValues[1].trim()
                val fullMatch = m.value
                val isJumpable = clickableBookTitles.any {
                    it.equals(bookTitle, ignoreCase = true) ||
                        (bookTitle.length >= 2 && (it.contains(bookTitle, ignoreCase = true) || bookTitle.contains(it, ignoreCase = true)))
                }
                if (isJumpable) {
                    pushLink(
                        LinkAnnotation.Clickable(
                            tag = "crossbook_title",
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = accent,
                                    fontWeight = FontWeight.SemiBold,
                                    textDecoration = TextDecoration.Underline
                                )
                            ),
                            linkInteractionListener = { onClickBookTitle(bookTitle) }
                        )
                    )
                    append(fullMatch)
                    pop()
                } else {
                    append(fullMatch)
                }
                lastIdx = m.range.last + 1
            }
            if (lastIdx < text.length) {
                append(text.substring(lastIdx))
            }
        }
    }
    Text(
        text = annotated,
        fontSize = 13.5.sp,
        lineHeight = 21.sp,
        color = textColor
    )
}

/**
 * 新手无 Key 时的友好引导卡：「30 秒配好 AI」，一键直达免费模型预设
 */
@Composable
fun AiSetupGuideBottomSheet(
    visible: Boolean,
    onOpenFreePreset: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent

    LiquidGlassBottomSheet(
        visible = visible,
        title = "30 秒配好 AI",
        subtitle = "还没检测到可用 API Key，小荟陪你轻松接好免费通道",
        onDismiss = onDismiss
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                sizeDp = 72.dp,
                pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.HAPPY
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(16.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SetupStepRow("1", "打开模型通道配置，选「魔塔 / 智谱」等免费预设", isDark, accent)
                SetupStepRow("2", "粘贴你的 API Key（平台官网免费申请，30 秒搞定）", isDark, accent)
                SetupStepRow("3", "点「测速」确认通畅后保存，即可开始精读与梳理", isDark, accent)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    AiPillActionButton("稍后再说", isPrimary = false, fillWidth = true, onClick = onDismiss)
                }
                Box(modifier = Modifier.weight(1.6f)) {
                    AiPillActionButton(
                        text = "一键配置免费模型",
                        isPrimary = true,
                        fillWidth = true,
                        onClick = {
                            onDismiss()
                            onOpenFreePreset()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupStepRow(num: String, text: String, isDark: Boolean, accent: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(Capsule())
                .background(accent.copy(alpha = if (isDark) 0.24f else 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text(num, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = accent)
        }
        Text(
            text = text,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            color = if (isDark) Color(0xFFE0E8F6) else Color(0xFF283246)
        )
    }
}
