package com.shuhui.reader.ui.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.LiquidGlassBottomSheet
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.model.BookItem
import com.shuhui.reader.core.network.DiscoverAndQuarkService
import com.shuhui.reader.ui.discover.ShuhuiMiniMascot
import com.shuhui.reader.ui.discover.ShuhuiWalkingLoader
import com.shuhui.reader.ui.sheets.AiPillActionButton

/**
 * 多源书籍元数据补全对比勾选弹层（灵感来自 github.com/heartleo/zlib 的 metadata skill）：
 * - 支持切换豆瓣读书 / Open Library / Google Books 候选条目
 * - 逐项展示 旧值 → 新值（封面、书名、作者、出版社、年份、ISBN）
 * - 默认仅勾选原本为空的字段，避免误覆盖用户已编辑的内容
 */
@Composable
fun MetadataEnrichSheet(
    visible: Boolean,
    book: BookItem?,
    isLoading: Boolean,
    candidates: List<DiscoverAndQuarkService.BookMetadataMatch>,
    errorMessage: String? = null,
    onApplySelected: (
        match: DiscoverAndQuarkService.BookMetadataMatch,
        applyCover: Boolean,
        applyTitle: Boolean,
        applyAuthor: Boolean
    ) -> Unit,
    onRetry: () -> Unit = {},
    onDismiss: () -> Unit
) {
    if (book == null) return
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent

    var selectedIdx by remember(candidates) { mutableIntStateOf(0) }
    val active = candidates.getOrNull(selectedIdx.coerceIn(0, (candidates.size - 1).coerceAtLeast(0)))

    val oldTitle = book.title.trim()
    val oldAuthor = book.author.trim().takeUnless { it == "未知作者" || it == "本地导入" }.orEmpty()
    val hasCover = !book.coverImagePath.isNullOrBlank()

    var pickCover by remember(active) { mutableStateOf(active?.coverUrl?.isNotBlank() == true && !hasCover) }
    var pickTitle by remember(active) { mutableStateOf(active != null && oldTitle.isBlank() && active.title.isNotBlank()) }
    var pickAuthor by remember(active) { mutableStateOf(active != null && oldAuthor.isBlank() && active.author.isNotBlank()) }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "联网补全书籍信息",
        subtitle = "《${book.title}》 · 对比勾选后写入，不误覆盖",
        fullHeightFraction = 0.80f,
        scrollableBody = false,
        onDismiss = onDismiss,
        headerTrailing = {
            ShuhuiMiniMascot(
                sizeDp = 32.dp,
                pose = when {
                    isLoading -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.SEARCH
                    active != null -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.HAPPY
                    else -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.READ
                }
            )
        },
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AiPillActionButton("取消", isPrimary = false, onClick = onDismiss)
                Spacer(Modifier.weight(1f))
                AiPillActionButton(
                    text = "应用所选",
                    isPrimary = true,
                    onClick = {
                        if (active != null) {
                            onApplySelected(active, pickCover, pickTitle, pickAuthor)
                        }
                    }
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxWidth().height(220.dp)) {
                        ShuhuiWalkingLoader(
                            isDark = isDark,
                            progress = 0,
                            statusText = "小荟正在豆瓣 / Open Library / Google 查书",
                            pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.SEARCH
                        )
                    }
                }
                !errorMessage.isNullOrBlank() || candidates.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ShuhuiMiniMascot(
                            sizeDp = 42.dp,
                            pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.PUZZLED
                        )
                        Text(
                            text = errorMessage ?: "暂未找到匹配条目，可尝试先修正书名后再查",
                            fontSize = 13.sp,
                            color = Color.Gray
                        )
                        AiPillActionButton("重新查找", isPrimary = false, onClick = onRetry)
                    }
                }
                else -> {
                    // 多源候选切换条
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        candidates.forEachIndexed { idx, c ->
                            val sel = idx == selectedIdx
                            Box(
                                modifier = Modifier
                                    .clip(Capsule())
                                    .background(
                                        if (sel) accent
                                        else if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
                                    )
                                    .clickable { selectedIdx = idx }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "${c.source} · ${c.title.take(8)}",
                                    fontSize = 12.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (sel) Color.White else if (isDark) Color(0xFFD6E0F2) else Color(0xFF334155)
                                )
                            }
                        }
                    }

                    if (active != null) {
                        // 对比勾选卡片列表
                        if (active.coverUrl.isNotBlank()) {
                            MetaDiffRow(
                                fieldName = "高清封面",
                                oldValue = if (hasCover) "已有本地封面" else "（空）",
                                newValue = "来自 ${active.source} 高清图",
                                checked = pickCover,
                                isFill = !hasCover,
                                isDark = isDark,
                                onToggle = { pickCover = it }
                            )
                        }
                        MetaDiffRow(
                            fieldName = "书名",
                            oldValue = oldTitle.ifBlank { "（空）" },
                            newValue = active.title,
                            checked = pickTitle,
                            isFill = oldTitle.isBlank(),
                            isDark = isDark,
                            onToggle = { pickTitle = it }
                        )
                        if (active.author.isNotBlank()) {
                            MetaDiffRow(
                                fieldName = "作者",
                                oldValue = oldAuthor.ifBlank { "（空）" },
                                newValue = active.author,
                                checked = pickAuthor,
                                isFill = oldAuthor.isBlank(),
                                isDark = isDark,
                                onToggle = { pickAuthor = it }
                            )
                        }
                        if (active.publisher.isNotBlank() || active.year.isNotBlank() || active.isbn.isNotBlank()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(14.dp))
                                    .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("参考出版信息", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = accent)
                                if (active.publisher.isNotBlank()) Text("出版社：${active.publisher}", fontSize = 12.sp, color = Color.Gray)
                                if (active.year.isNotBlank()) Text("年份：${active.year}", fontSize = 12.sp, color = Color.Gray)
                                if (active.isbn.isNotBlank()) Text("ISBN：${active.isbn}", fontSize = 12.sp, color = Color.Gray)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaDiffRow(
    fieldName: String,
    oldValue: String,
    newValue: String,
    checked: Boolean,
    isFill: Boolean,
    isDark: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val accent = LocalAppTheme.current.accent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(14.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
            .border(
                width = 0.8.dp,
                color = if (checked) accent.copy(alpha = 0.45f) else Color.Transparent,
                shape = RoundedRectangle(14.dp)
            )
            .clickable { onToggle(!checked) }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = onToggle)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = fieldName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF182030)
                )
                val isSame = !isFill && oldValue.trim() == newValue.trim()
                val badgeText = when {
                    isFill -> "补空"
                    isSame -> "一致"
                    else -> "覆盖"
                }
                val badgeColor = when {
                    isFill -> Color(0xFF10B981)
                    isSame -> Color.Gray
                    else -> Color(0xFFF59E0B)
                }
                Text(
                    text = badgeText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeColor,
                    modifier = Modifier
                        .clip(Capsule())
                        .background(badgeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
            Text(
                text = "旧：$oldValue",
                fontSize = 11.5.sp,
                color = Color.Gray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "新：$newValue",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
