package com.shuhui.reader.ui.discover

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.GlassIslandIconButton
import com.shuhui.reader.core.glass.LiquidGlassBottomSheet
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.glass.liquidGlassSurface
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.HapticKind
import com.shuhui.reader.core.model.ToastLevel
import com.shuhui.reader.core.network.DiscoverAndQuarkService
import com.shuhui.reader.core.network.ZLibBookEntry
import com.shuhui.reader.core.network.ZLibSession
import com.shuhui.reader.core.network.ZLibraryEapiService
import com.shuhui.reader.ui.sheets.AiPillActionButton
import kotlinx.coroutines.launch

/**
 * Z-Library 原生书库抽屉（迁移自 github.com/heartleo/zlib 核心能力）：
 * - 顶部节点测速状态 + 账号登录/额度显示 + 浏览器打开兜底
 * - 搜书 / 热门 / 推荐 / 收藏 / 历史 五大标签
 * - 格式筛选（EPUB/PDF/MOBI）与语言筛选（中文/English）
 * - 一键下载自动入库书架
 */
@Composable
fun ZLibrarySheet(
    visible: Boolean,
    session: ZLibSession,
    discoverService: DiscoverAndQuarkService?,
    zLibService: ZLibraryEapiService?,
    initialQuery: String = "",
    autoSearchSeq: Int = 0,
    previewBooks: List<ZLibBookEntry>? = null,
    previewLatencyMs: Long = 286L,
    onUpdateSession: (ZLibSession) -> Unit = {},
    onLogout: () -> Unit = {},
    onDownloadToShelf: (ZLibBookEntry) -> Unit = {},
    onOpenInBrowser: (String) -> Unit = {},
    onShowToast: (String, ToastLevel) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val scope = rememberCoroutineScope()
    val inPreview = LocalInspectionMode.current

    var activeTab by remember { mutableStateOf("search") } // search | popular | recommended | favorites | history
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var selectedExt by remember { mutableStateOf("epub") } // "" | epub | pdf | mobi
    var selectedLang by remember { mutableStateOf("chinese") } // "" | chinese | english
    var filtersExpanded by remember { mutableStateOf(false) }
    var showLoginCard by remember { mutableStateOf(false) }
    var emailInput by remember { mutableStateOf(session.email) }
    var pwdInput by remember { mutableStateOf("") }

    var latencyMs by remember { mutableStateOf(if (inPreview) previewLatencyMs else -1L) }
    var isProbing by remember { mutableStateOf(false) }
    var isLoggingIn by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var downloadingId by remember { mutableStateOf<String?>(null) }
    var books by remember(previewBooks) { mutableStateOf(previewBooks ?: emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var lastHandledSearchSeq by remember { mutableIntStateOf(0) }

    fun runSearch(targetQuery: String = query) {
        val svc = zLibService ?: return
        val q = targetQuery.trim()
        if (q.isEmpty()) {
            onShowToast("请输入要搜索的书名或作者", ToastLevel.INFO)
            return
        }
        query = q
        activeTab = "search"
        isLoading = true
        errorMsg = null
        scope.launch {
            val exts = if (selectedExt.isNotBlank()) listOf(selectedExt) else emptyList()
            svc.searchBooks(session, q, extensions = exts, language = selectedLang).onSuccess { list ->
                books = list
            }.onFailure { err ->
                errorMsg = err.message ?: "搜索失败"
                books = emptyList()
            }
            isLoading = false
        }
    }

    fun loadTab(tab: String) {
        activeTab = tab
        if (tab == "search") return
        if (inPreview) return
        val svc = zLibService ?: return
        if ((tab == "favorites" || tab == "history") && !session.isLoggedIn) {
            books = emptyList()
            errorMsg = null
            showLoginCard = true
            return
        }
        isLoading = true
        errorMsg = null
        scope.launch {
            svc.fetchList(session, tab).onSuccess { list ->
                books = list
            }.onFailure { err ->
                errorMsg = err.message ?: "加载失败"
                books = emptyList()
            }
            isLoading = false
        }
    }

    LaunchedEffect(visible, autoSearchSeq) {
        if (visible && !inPreview && zLibService != null && autoSearchSeq > lastHandledSearchSeq && initialQuery.isNotBlank()) {
            lastHandledSearchSeq = autoSearchSeq
            runSearch(initialQuery)
        }
    }

    LaunchedEffect(visible) {
        if (visible && !inPreview && zLibService != null && latencyMs < 0L) {
            isProbing = true
            val best = zLibService.probeAllDomains().firstOrNull { it.reachable }
            if (best != null) {
                latencyMs = best.latencyMs
                if (best.domain != session.domain) {
                    onUpdateSession(session.copy(domain = best.domain))
                }
            }
            isProbing = false
            if (session.isLoggedIn) {
                zLibService.fetchProfile(session).onSuccess { onUpdateSession(it) }
            }
        }
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "Z-Library 原生书库",
        subtitle = if (latencyMs >= 0L) "${session.hostLabel} · ${latencyMs}ms" else "直连 EAPI · 自动测速探活 · 一键下载入库",
        fullHeightFraction = 0.92f,
        scrollableBody = false,
        onDismiss = onDismiss,
        headerTrailing = {
            GlassIslandIconButton(
                icon = Icons.Outlined.Speed,
                contentDescription = "重新测速",
                onClick = {
                    val svc = zLibService ?: return@GlassIslandIconButton
                    isProbing = true
                    scope.launch {
                        val best = svc.probeAllDomains().firstOrNull { it.reachable }
                        if (best != null) {
                            latencyMs = best.latencyMs
                            onUpdateSession(session.copy(domain = best.domain))
                            onShowToast("最快节点：${best.hostLabel}（${best.latencyMs}ms）", ToastLevel.SUCCESS)
                        } else {
                            onShowToast("暂无可达镜像节点，可尝试浏览器打开", ToastLevel.WARN)
                        }
                        isProbing = false
                    }
                }
            )
            GlassIslandIconButton(
                icon = Icons.Outlined.OpenInBrowser,
                contentDescription = "用手机浏览器打开",
                onClick = { onOpenInBrowser(session.domain) }
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. 节点 & 账号额度状态栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
                    .background(appTheme.accent.copy(alpha = if (isDark) 0.14f else 0.08f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                        tint = appTheme.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    val statusLabel = when {
                        isProbing -> "正在测速探测镜像…"
                        session.isLoggedIn && session.dailyRemaining >= 0 ->
                            "${session.name.ifBlank { session.email.substringBefore('@') }} · 今日余 ${session.dailyRemaining}/${session.dailyAllowed}"
                        session.isLoggedIn -> "${session.name.ifBlank { session.email.substringBefore('@') }} · 已登录"
                        else -> "未登录（登录后可下载入库）"
                    }
                    Text(
                        text = statusLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isDark) Color(0xFFD6E0F2) else Color(0xFF283448),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (session.isLoggedIn) "退出" else if (showLoginCard) "收起" else "登录",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = appTheme.accent,
                    modifier = Modifier
                        .clip(Capsule())
                        .clickable {
                            haptics?.perform(HapticKind.TICK)
                            if (session.isLoggedIn) onLogout() else showLoginCard = !showLoginCard
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            // 2. 可折叠登录卡片
            AnimatedVisibility(visible = showLoginCard && !session.isLoggedIn) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(16.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = emailInput,
                        onValueChange = { emailInput = it },
                        placeholder = { Text("Z-Library 邮箱", fontSize = 13.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White,
                            unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.06f) else Color.White,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        shape = RoundedRectangle(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextField(
                        value = pwdInput,
                        onValueChange = { pwdInput = it },
                        placeholder = { Text("密码", fontSize = 13.sp) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White,
                            unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.06f) else Color.White,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        shape = RoundedRectangle(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        AiPillActionButton(
                            text = if (isLoggingIn) "登录中…" else "登录账号",
                            isPrimary = true,
                            onClick = {
                                val svc = zLibService ?: return@AiPillActionButton
                                if (emailInput.isBlank() || pwdInput.isBlank()) {
                                    onShowToast("请填写邮箱和密码", ToastLevel.WARN)
                                    return@AiPillActionButton
                                }
                                isLoggingIn = true
                                scope.launch {
                                    svc.login(session.domain, emailInput, pwdInput).onSuccess { newSess ->
                                        onUpdateSession(newSess)
                                        pwdInput = ""
                                        showLoginCard = false
                                        onShowToast("登录成功！今日剩余额度：${newSess.dailyRemaining}", ToastLevel.SUCCESS)
                                    }.onFailure { err ->
                                        onShowToast("登录失败：${err.message}", ToastLevel.ERROR)
                                    }
                                    isLoggingIn = false
                                }
                            }
                        )
                    }
                }
            }

            // 3. 功能标签条：搜书 | 热门 | 推荐 | 收藏 | 历史
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "search" to "搜书",
                    "popular" to "热门",
                    "recommended" to "推荐",
                    "favorites" to "收藏",
                    "history" to "历史"
                ).forEach { (id, label) ->
                    val selected = activeTab == id
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(
                                if (selected) appTheme.accent
                                else if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
                            )
                            .clickable {
                                haptics?.perform(HapticKind.TICK)
                                loadTab(id)
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) Color.White else if (isDark) Color(0xFFD6E0F2) else Color(0xFF334155)
                        )
                    }
                }
            }

            // 4. 搜索框 + 格式/语言筛选
            if (activeTab == "search") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜索书名 / 作者 / ISBN…", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f),
                            unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        shape = Capsule(),
                        modifier = Modifier.weight(1f)
                    )
                    AiPillActionButton("搜索", isPrimary = true, onClick = { runSearch() })
                }

                val extLabel = when (selectedExt) {
                    "epub" -> "EPUB"
                    "pdf" -> "PDF"
                    "mobi" -> "MOBI"
                    else -> "全部格式"
                }
                val langLabel = when (selectedLang) {
                    "chinese" -> "中文"
                    "english" -> "English"
                    else -> "全部语言"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZLibFilterChip(label = extLabel, selected = selectedExt.isNotBlank(), isDark = isDark) {
                        filtersExpanded = !filtersExpanded
                    }
                    ZLibFilterChip(label = langLabel, selected = selectedLang.isNotBlank(), isDark = isDark) {
                        filtersExpanded = !filtersExpanded
                    }
                    ZLibFilterChip(
                        label = if (filtersExpanded) "收起筛选 ▴" else "更多筛选 ▾",
                        selected = false,
                        isDark = isDark
                    ) {
                        filtersExpanded = !filtersExpanded
                    }
                }
                AnimatedVisibility(visible = filtersExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("epub" to "EPUB", "pdf" to "PDF", "mobi" to "MOBI", "" to "全部格式").forEach { (ext, label) ->
                                val sel = selectedExt == ext
                                ZLibFilterChip(label = label, selected = sel, isDark = isDark) {
                                    selectedExt = ext
                                    if (query.isNotBlank()) runSearch()
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("chinese" to "中文", "english" to "English", "" to "全部语言").forEach { (lang, label) ->
                                val sel = selectedLang == lang
                                ZLibFilterChip(label = label, selected = sel, isDark = isDark) {
                                    selectedLang = lang
                                    if (query.isNotBlank()) runSearch()
                                }
                            }
                        }
                    }
                }
            }

            // 5. 结果列表
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    isLoading -> {
                        ShuhuiWalkingLoader(
                            isDark = isDark,
                            progress = 0,
                            statusText = "小荟正在翻找 Z-Library",
                            pose = ShuhuiMascotPose.SEARCH
                        )
                    }
                    !errorMsg.isNullOrBlank() -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ShuhuiMiniMascot(sizeDp = 42.dp, pose = ShuhuiMascotPose.PUZZLED)
                            Text(errorMsg.orEmpty(), fontSize = 13.sp, color = Color(0xFFEF4444))
                            AiPillActionButton("用浏览器打开", isPrimary = false) { onOpenInBrowser(session.domain) }
                        }
                    }
                    books.isEmpty() -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ShuhuiMiniMascot(sizeDp = 46.dp, pose = ShuhuiMascotPose.IDLE)
                            Text(
                                text = if (activeTab == "search") "输入书名或作者开始搜索，支持一键下载入书架" else "暂无数据，可尝试切换标签或登录后查看",
                                fontSize = 13.sp,
                                color = Color.Gray
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(books, key = { it.fullId }) { item ->
                                ZLibBookCard(
                                    entry = item,
                                    isDark = isDark,
                                    isDownloading = downloadingId == item.fullId,
                                    discoverService = discoverService,
                                    onDownload = {
                                        if (!session.isLoggedIn && !inPreview) {
                                            showLoginCard = true
                                            onShowToast("请先登录 Z-Library 账号后再下载", ToastLevel.WARN)
                                        } else {
                                            downloadingId = item.fullId
                                            onDownloadToShelf(item)
                                            scope.launch {
                                                kotlinx.coroutines.delay(1500L)
                                                if (downloadingId == item.fullId) downloadingId = null
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZLibFilterChip(
    label: String,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val accent = LocalAppTheme.current.accent
    Box(
        modifier = Modifier
            .clip(Capsule())
            .background(
                if (selected) accent.copy(alpha = 0.16f)
                else if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)
            )
            .border(
                width = 0.8.dp,
                color = if (selected) accent.copy(alpha = 0.55f) else Color.Transparent,
                shape = Capsule()
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) accent else if (isDark) Color(0xFFB5C4DC) else Color(0xFF566277)
        )
    }
}

@Composable
private fun ZLibBookCard(
    entry: ZLibBookEntry,
    isDark: Boolean,
    isDownloading: Boolean,
    discoverService: DiscoverAndQuarkService?,
    onDownload: () -> Unit
) {
    val accent = LocalAppTheme.current.accent
    val bmp by produceState<Bitmap?>(initialValue = null, entry.coverUrl) {
        if (entry.coverUrl.isNotBlank() && discoverService != null) {
            value = discoverService.loadProxiedCoverBitmap(entry.coverUrl)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                isDark = isDark,
                shape = RoundedRectangle(18.dp),
                blurDp = 12.dp,
                fastCardMode = true
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(72.dp)
                .clip(RoundedRectangle(8.dp))
                .background(accent.copy(alpha = if (isDark) 0.18f else 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            val coverBmp = bmp
            if (coverBmp != null) {
                Image(
                    bitmap = coverBmp.asImageBitmap(),
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = entry.title.take(6),
                    fontSize = 11.5.sp,
                    lineHeight = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = entry.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF182030),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.author,
                fontSize = 12.sp,
                color = Color.Gray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val metaParts = listOfNotNull(
                entry.extension.takeIf { it.isNotBlank() },
                entry.filesizeString.takeIf { it.isNotBlank() },
                entry.year.takeIf { it.isNotBlank() },
                entry.language.takeIf { it.isNotBlank() }
            )
            if (metaParts.isNotEmpty()) {
                Text(
                    text = metaParts.joinToString(" · "),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = accent
                )
            }
        }

        Box(
            modifier = Modifier
                .clip(Capsule())
                .background(accent)
                .clickable(enabled = !isDownloading, onClick = onDownload)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            if (isDownloading) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudDownload,
                        contentDescription = "下载入库",
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                    Text("入库", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}
