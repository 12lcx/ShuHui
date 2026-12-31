package com.shuhui.reader.ui.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.diagnostics.BugReportManager
import com.shuhui.reader.core.diagnostics.CrashLogRecord
import com.shuhui.reader.core.diagnostics.SavedBugFeedback
import com.shuhui.reader.core.glass.LiquidGlassBottomSheet
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.glass.shuHuiSwitchColors
import com.shuhui.reader.core.model.ToastLevel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 用户 Bug 收集与崩溃诊断面板（挂在 MainActivity 顶层根布局，严禁放进 layerBackdrop 子树内）：
 * - 自动呈现最近未读崩溃堆栈，支持一键附带
 * - 支持选择问题分类、填写现象与复现步骤、自动脱敏 API Key 与 Cookie
 * - 一键复制 Markdown 诊断包 / 调用系统分享发给开发者，同时本地留存历史反馈便于回看
 */
@Composable
fun BugReportBottomSheet(
    visible: Boolean,
    crashLogs: List<CrashLogRecord>,
    savedFeedbacks: List<SavedBugFeedback>,
    extraContextSummary: String = "",
    onClearCrashLogs: () -> Unit = {},
    onFeedbackSaved: () -> Unit = {},
    onShowToast: (String, ToastLevel) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val context = LocalContext.current
    val titleColor = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1D2433)
    val subColor = if (isDark) Color(0xFF93A3BE) else Color(0xFF647084)
    val cardBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)

    val latestCrash = crashLogs.firstOrNull()
    var selectedCategory by remember(visible, latestCrash?.id) {
        mutableStateOf(if (latestCrash != null) "闪退崩溃" else "阅读排版")
    }
    var description by remember(visible) { mutableStateOf("") }
    var steps by remember(visible) { mutableStateOf("") }
    var includeCrash by remember(visible, latestCrash?.id) { mutableStateOf(latestCrash != null) }
    var includeRuntimeLogs by remember(visible) { mutableStateOf(true) }
    var showPreview by remember(visible) { mutableStateOf(false) }

    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    fun buildReport(): String = BugReportManager.buildDiagnosticMarkdown(
        context = context,
        category = selectedCategory,
        description = description,
        steps = steps,
        includeLatestCrash = includeCrash && latestCrash != null,
        includeRuntimeLogs = includeRuntimeLogs,
        latestCrash = latestCrash,
        extraContextSummary = extraContextSummary
    )

    LiquidGlassBottomSheet(
        visible = visible,
        title = "问题反馈与诊断",
        subtitle = "自动附带诊断日志，已隐藏密钥与账号信息",
        fullHeightFraction = 0.88f,
        onDismiss = onDismiss,
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(Capsule())
                        .background(if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f))
                        .clickable {
                            val report = buildReport()
                            BugReportManager.saveBugFeedback(
                                context = context,
                                category = selectedCategory,
                                description = description,
                                steps = steps,
                                attachedCrashId = if (includeCrash) latestCrash?.id else null,
                                reportMarkdown = report
                            )
                            onFeedbackSaved()
                            runCatching {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("书荟诊断报告", report))
                            }
                            onShowToast("诊断报告已复制，直接粘贴发给开发者即可", ToastLevel.SUCCESS)
                        }
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = titleColor, modifier = Modifier.size(15.dp))
                    Text("复制诊断包", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = titleColor)
                }

                Row(
                    modifier = Modifier
                        .weight(1.25f)
                        .clip(Capsule())
                        .background(appTheme.accent)
                        .clickable {
                            val report = buildReport()
                            BugReportManager.saveBugFeedback(
                                context = context,
                                category = selectedCategory,
                                description = description,
                                steps = steps,
                                attachedCrashId = if (includeCrash) latestCrash?.id else null,
                                reportMarkdown = report
                            )
                            onFeedbackSaved()
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "书荟 Bug 反馈 [$selectedCategory]")
                                putExtra(Intent.EXTRA_TEXT, report)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(shareIntent, "分享诊断报告给开发者"))
                            }.onFailure {
                                onShowToast("无法拉起分享面板，已为你保存到本地记录", ToastLevel.WARN)
                            }
                        }
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Text("分享给开发者", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. 检测到近期闪退记录时的醒目提示卡
            if (latestCrash != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(16.dp))
                        .background(Color(0xFFEF4444).copy(alpha = if (isDark) 0.14f else 0.07f))
                        .border(0.75.dp, Color(0xFFEF4444).copy(alpha = 0.28f), RoundedRectangle(16.dp))
                        .padding(13.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.BugReport, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                            Text(
                                text = "捕获到 ${crashLogs.size} 条崩溃记录",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFEF4444)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .clip(Capsule())
                                .clickable(onClick = onClearCrashLogs)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = subColor, modifier = Modifier.size(13.dp))
                            Text("清空", fontSize = 11.sp, color = subColor)
                        }
                    }
                    Text(
                        text = "${timeFmt.format(Date(latestCrash.timestamp))} · ${latestCrash.exceptionSummary}",
                        fontSize = 11.5.sp,
                        color = titleColor.copy(alpha = 0.9f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 2. 问题分类（单行水平滚动胶囊，右侧补柔和渐隐暗示可滑动）
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("问题类型", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = subColor)
                val fadeBg = if (isDark) appTheme.glassBody.copy(alpha = 0.96f) else Color(0xFFFAF8F4)
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(end = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BugReportManager.BUG_CATEGORIES.forEach { cat ->
                            val active = selectedCategory == cat
                            Text(
                                text = cat,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) Color.White else titleColor.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .clip(Capsule())
                                    .background(if (active) appTheme.accent else cardBg)
                                    .border(0.7.dp, if (active) appTheme.accent else cardBorder, Capsule())
                                    .clickable { selectedCategory = cat }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(26.dp)
                            .height(34.dp)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(Color.Transparent, fadeBg)
                                )
                            )
                    )
                }
            }

            // 3. 问题描述与复现步骤
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("遇到什么问题（选填）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = subColor)
                TextField(
                    value = description,
                    onValueChange = { description = it },
                    placeholder = { Text("例如：点开某本 EPUB 翻到第 3 章时闪退 / 网文某书源搜不到结果…", fontSize = 12.5.sp, color = subColor.copy(alpha = 0.7f)) },
                    minLines = 3,
                    maxLines = 5,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = cardBg,
                        unfocusedContainerColor = cardBg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = titleColor,
                        unfocusedTextColor = titleColor
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(14.dp))
                        .border(0.7.dp, cardBorder, RoundedRectangle(14.dp))
                )
                TextField(
                    value = steps,
                    onValueChange = { steps = it },
                    placeholder = { Text("复现步骤（选填）：1. 打开… 2. 点击…", fontSize = 12.sp, color = subColor.copy(alpha = 0.7f)) },
                    minLines = 2,
                    maxLines = 4,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = cardBg,
                        unfocusedContainerColor = cardBg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = titleColor,
                        unfocusedTextColor = titleColor
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(14.dp))
                        .border(0.7.dp, cardBorder, RoundedRectangle(14.dp))
                )
            }

            // 4. 诊断附件开关
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(16.dp))
                    .background(cardBg)
                    .border(0.7.dp, cardBorder, RoundedRectangle(16.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (latestCrash != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("附带最近闪退记录", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = titleColor)
                            Text("帮助更快定位闪退原因", fontSize = 11.sp, color = subColor)
                        }
                        Switch(
                            checked = includeCrash,
                            onCheckedChange = { includeCrash = it },
                            colors = shuHuiSwitchColors()
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("附带运行诊断日志", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = titleColor)
                        Text("机型、版本与最近操作记录，自动隐藏账号与密钥", fontSize = 11.sp, color = subColor)
                    }
                    Switch(
                        checked = includeRuntimeLogs,
                        onCheckedChange = { includeRuntimeLogs = it },
                        colors = shuHuiSwitchColors()
                    )
                }
            }

            // 5. 可展开预览诊断包
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
                    .background(cardBg)
                    .border(0.7.dp, cardBorder, RoundedRectangle(14.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showPreview = !showPreview }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("预览即将导出的诊断内容", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = titleColor)
                    Icon(
                        imageVector = if (showPreview) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = subColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (showPreview) {
                    val previewText = remember(selectedCategory, description, steps, includeCrash, includeRuntimeLogs, latestCrash?.id) {
                        buildReport()
                    }
                    Text(
                        text = previewText.take(2400),
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace,
                        color = subColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                    )
                }
            }

            // 6. 近期本地已记录的反馈摘要（最多 3 条）
            if (savedFeedbacks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("最近本地反馈记录 (${savedFeedbacks.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = subColor)
                    savedFeedbacks.take(3).forEach { fb ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(12.dp))
                                .background(cardBg)
                                .clickable {
                                    runCatching {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("书荟历史诊断报告", fb.reportMarkdown))
                                    }
                                    onShowToast("已复制历史反馈报告", ToastLevel.INFO)
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "[${fb.category}] ${fb.description.ifBlank { "附带诊断日志的反馈" }}",
                                    fontSize = 12.sp,
                                    color = titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = timeFmt.format(Date(fb.createdAt)) + " · 点击再次复制",
                                    fontSize = 10.5.sp,
                                    color = subColor
                                )
                            }
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = subColor, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
    }
}
