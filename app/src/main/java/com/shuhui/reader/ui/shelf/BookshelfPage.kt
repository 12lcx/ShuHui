package com.shuhui.reader.ui.shelf

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.*
import com.shuhui.reader.core.haptics.LocalAccessibilityPrefs
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.*
import com.shuhui.reader.ui.components.BookItemCover
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 规格 1.2 书架主页：
 * - 顶部区：页标题 + 右侧液态玻璃操作岛（搜索 / 添加[本地文件、文件夹批量、夸克网盘] / 更多[视图切换、AI设置、外观与触觉]）
 * - 展开态：排序控制条（「全部藏书」折叠切换按钮 + 最近 / 书名 / 进度三种排序）→ 三列竖版封面网格（宽屏自适应多列）或列表视图
 * - 折叠态：中央大封面 3D 视差轮播 + 阅读进度环，左右滑动切书，底部一个「全部藏书」按钮
 * - 预留底部液态导航安全间距，展开态与折叠态平滑切换无跳动
 * - 删除书籍支持 BiliPai 同源粒子消散 + 邻卡微抖动
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookshelfPage(
    books: List<BookItem>,
    sort: ShelfSort,
    isExpanded: Boolean,
    isListView: Boolean,
    dissolvingBookId: String?,
    onToggleExpanded: () -> Unit,
    onChangeSort: (ShelfSort) -> Unit,
    onToggleListView: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onInspectBookDetail: (BookItem) -> Unit,
    onConfirmDissolveDelete: (String) -> Unit,
    onImportSingleFile: () -> Unit,
    onImportFolder: () -> Unit,
    onOpenQuarkDrive: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenGeneralSettings: () -> Unit,
    onOpenCrossBookAsk: () -> Unit = {},
    onTrySampleBook: () -> Unit = {}
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val a11y = LocalAccessibilityPrefs.current

    var searchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var addMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var heartBurstId by remember { mutableIntStateOf(0) }

    val filteredBooks = remember(books, sort, searchQuery) {
        val base = if (searchQuery.isBlank()) books else {
            val q = searchQuery.trim()
            books.filter { it.title.contains(q, true) || it.author.contains(q, true) }
        }
        when (sort) {
            ShelfSort.RECENT -> base.sortedByDescending { it.lastReadAt }
            ShelfSort.TITLE -> base.sortedBy { it.title }
            ShelfSort.PROGRESS -> base.sortedByDescending { it.progress }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部小女孩读书简笔画图标（双击满屏撒爱心彩蛋）+ 右侧操作岛
        LiquidGlassTopHeader(
            title = "书荟",
            subtitle = if (books.isEmpty()) "藏书 0 册" else "藏书 ${books.size} 册 ${if (isExpanded) "▴" else "▾"}",
            isDark = isDark,
            onSubtitleClick = if (books.isNotEmpty()) {
                {
                    haptics?.perform(HapticKind.TOGGLE)
                    onToggleExpanded()
                }
            } else null,
            leadingContent = {
                val appTheme = LocalAppTheme.current
                val iconTint = if (appTheme.isDark == isDark) appTheme.textPrimary else if (isDark) Color(0xFFF3F6FC) else Color(0xFF171C26)
                val iconBounce = remember { Animatable(1f) }
                LaunchedEffect(heartBurstId) {
                    if (heartBurstId > 0) {
                        iconBounce.snapTo(1.22f)
                        iconBounce.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 420f))
                    }
                }
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_shuhui_adaptive_mono),
                    contentDescription = "书荟",
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(iconTint),
                    modifier = Modifier
                        .size(54.dp)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    haptics?.perform(HapticKind.DOUBLE)
                                    heartBurstId++
                                }
                            )
                        }
                        .graphicsLayer {
                            scaleX = 1.44f * iconBounce.value
                            scaleY = 1.44f * iconBounce.value
                        }
                )
            }
        ) {
            if (isExpanded) {
                GlassIslandIconButton(
                    icon = if (searchActive) Icons.Outlined.Close else Icons.Outlined.Search,
                    contentDescription = "搜索藏书",
                    onClick = {
                        searchActive = !searchActive
                        if (!searchActive) searchQuery = ""
                    }
                )
            }
            Box {
                GlassIslandIconButton(
                    icon = Icons.Outlined.Add,
                    contentDescription = "导入书籍",
                    onClick = { addMenuOpen = true }
                )
                DropdownMenu(
                    expanded = addMenuOpen,
                    onDismissRequest = { addMenuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("导入本地书籍文件") },
                        leadingIcon = { Icon(Icons.Outlined.FileOpen, null) },
                        onClick = {
                            addMenuOpen = false
                            onImportSingleFile()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("批量导入文件夹") },
                        leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) },
                        onClick = {
                            addMenuOpen = false
                            onImportFolder()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("从夸克网盘导入") },
                        leadingIcon = { Icon(Icons.Outlined.CloudDownload, null) },
                        onClick = {
                            addMenuOpen = false
                            onOpenQuarkDrive()
                        }
                    )
                }
            }
            GlassIslandIconButton(
                icon = Icons.Rounded.AutoAwesome,
                contentDescription = "跨书问问",
                onClick = {
                    haptics?.perform(HapticKind.TAP)
                    onOpenCrossBookAsk()
                }
            )
            GlassIslandIconButton(
                icon = Icons.Outlined.CloudQueue,
                contentDescription = "夸克网盘备份与导入",
                onClick = onOpenQuarkDrive
            )
            GlassIslandIconButton(
                icon = Icons.Outlined.Settings,
                contentDescription = "应用设置",
                onClick = onOpenGeneralSettings
            )
        }

        if (searchActive) {
            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("筛选书名或作者…", fontSize = 13.5.sp) },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.72f),
                    unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.72f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(Capsule())
            )
        }

        AnimatedContent(
            targetState = isExpanded,
            transitionSpec = {
                val dur = if (a11y.reduceMotion) 0 else 280
                if (targetState) {
                    // 进入书架页：从下方优雅滑入
                    (slideInVertically(tween(dur)) { it / 4 } + fadeIn(tween(dur))) togetherWith
                        (slideOutVertically(tween(dur)) { -it / 6 } + fadeOut(tween(dur)))
                } else {
                    // 返回大书首页：轻盈落下回位
                    (slideInVertically(tween(dur)) { -it / 6 } + fadeIn(tween(dur))) togetherWith
                        (slideOutVertically(tween(dur)) { it / 4 } + fadeOut(tween(dur)))
                }
            },
            modifier = Modifier.fillMaxSize(),
            label = "shelfModeSwitch"
        ) { expanded ->
            if (expanded) {
                // ==================== 书架 · 展开态（顶部继续下拉超过阈值震动后返回首页） ====================
                val shelfDensity = androidx.compose.ui.platform.LocalDensity.current
                val returnThresholdPx = with(shelfDensity) { 140.dp.toPx() }
                val pullDownOffset = remember { Animatable(0f) }
                val didReturnBuzz = remember { booleanArrayOf(false) }
                val shelfScope = rememberCoroutineScope()
                val pullDownConnection = remember(returnThresholdPx) {
                    object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                        override fun onPreScroll(
                            available: androidx.compose.ui.geometry.Offset,
                            source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
                        ): androidx.compose.ui.geometry.Offset {
                            if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput &&
                                available.y < 0f && pullDownOffset.value > 0f
                            ) {
                                val next = (pullDownOffset.value + available.y).coerceAtLeast(0f)
                                val consumed = next - pullDownOffset.value
                                shelfScope.launch { pullDownOffset.snapTo(next) }
                                if (next < returnThresholdPx) didReturnBuzz[0] = false
                                return androidx.compose.ui.geometry.Offset(0f, consumed)
                            }
                            return androidx.compose.ui.geometry.Offset.Zero
                        }

                        override fun onPostScroll(
                            consumed: androidx.compose.ui.geometry.Offset,
                            available: androidx.compose.ui.geometry.Offset,
                            source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
                        ): androidx.compose.ui.geometry.Offset {
                            if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput &&
                                available.y > 0f
                            ) {
                                val next = (pullDownOffset.value + available.y * 0.75f).coerceIn(0f, returnThresholdPx * 1.45f)
                                if (next >= returnThresholdPx && !didReturnBuzz[0]) {
                                    didReturnBuzz[0] = true
                                    haptics?.perform(HapticKind.SNAP)
                                } else if (next < returnThresholdPx && didReturnBuzz[0]) {
                                    didReturnBuzz[0] = false
                                }
                                shelfScope.launch { pullDownOffset.snapTo(next) }
                                return androidx.compose.ui.geometry.Offset(0f, available.y)
                            }
                            return androidx.compose.ui.geometry.Offset.Zero
                        }

                        override suspend fun onPreFling(
                            available: androidx.compose.ui.unit.Velocity
                        ): androidx.compose.ui.unit.Velocity {
                            if (pullDownOffset.value > 0f) {
                                val shouldReturn = pullDownOffset.value >= returnThresholdPx
                                didReturnBuzz[0] = false
                                if (shouldReturn) {
                                    pullDownOffset.snapTo(0f)
                                    onToggleExpanded()
                                } else {
                                    pullDownOffset.animateTo(0f, BiliPaiGlassSprings.settle())
                                }
                                return available
                            }
                            return androidx.compose.ui.unit.Velocity.Zero
                        }
                    }
                }
                val returnProgress = (pullDownOffset.value / returnThresholdPx).coerceIn(0f, 1f)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(pullDownConnection)
                        .graphicsLayer {
                            translationY = pullDownOffset.value * 0.52f
                            scaleX = 1f - returnProgress * 0.04f
                            scaleY = 1f - returnProgress * 0.04f
                            alpha = 1f - returnProgress * 0.22f
                        }
                ) {
                    // 排序控制条：左侧「全部藏书」折叠按钮 + 右侧「最近 / 书名 / 进度」液态胶囊 + 网格/列表切换
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .liquidGlassSurface(
                                    isDark = isDark,
                                    shape = Capsule(),
                                    blurDp = 14.dp,
                                    fastCardMode = true
                                )
                                .clickable {
                                    haptics?.perform(HapticKind.TOGGLE)
                                    onToggleExpanded()
                                }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ViewCarousel,
                                contentDescription = "折叠为轮播态",
                                tint = appTheme.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "全部藏书",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDark) Color(0xFFE9F0FC) else Color(0xFF1D2636)
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .liquidGlassSurface(
                                        isDark = isDark,
                                        shape = Capsule(),
                                        blurDp = 14.dp,
                                        fastCardMode = true
                                    )
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                ShelfSort.entries.forEach { s ->
                                    val sel = s == sort
                                    Box(
                                        modifier = Modifier
                                            .clip(Capsule())
                                            .background(
                                                if (sel) appTheme.accent
                                                else Color.Transparent
                                            )
                                            .clickable {
                                                haptics?.perform(HapticKind.TICK)
                                                onChangeSort(s)
                                            }
                                            .padding(horizontal = 11.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = s.label,
                                            fontSize = 12.sp,
                                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (sel) Color.White else if (isDark) Color(0xFFCBD7EC) else Color(0xFF435068)
                                        )
                                    }
                                }
                            }

                            GlassIslandIconButton(
                                icon = if (isListView) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                                contentDescription = "切换网格或列表视图",
                                onClick = onToggleListView
                            )
                        }
                    }

                    if (filteredBooks.isEmpty()) {
                        EmptyShelfPlaceholder(isDark, onImportSingleFile, onTrySampleBook)
                    } else if (!isListView) {
                        // 三列竖版封面网格（平板宽屏自适应多列），底部预留 104dp 避免液态玻璃底栏遮挡
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val cols = when {
                                maxWidth >= 840.dp -> 5
                                maxWidth >= 600.dp -> 4
                                else -> 3
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(cols),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 20.dp,
                                    end = 20.dp,
                                    top = 10.dp,
                                    bottom = 108.dp
                                ),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalArrangement = Arrangement.spacedBy(20.dp)
                            ) {
                                items(filteredBooks, key = { it.id }) { book ->
                                    ParticleDissolveBookBox(
                                        bookId = book.id,
                                        isDissolving = dissolvingBookId == book.id,
                                        onDissolveFinished = { onConfirmDissolveDelete(book.id) },
                                        modifier = Modifier.jiggleWhenSiblingDissolving(book.id)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .combinedClickable(
                                                    onClick = {
                                                        haptics?.perform(HapticKind.TAP)
                                                        onOpenBook(book)
                                                    },
                                                    onLongClick = {
                                                        haptics?.perform(HapticKind.LONG)
                                                        onInspectBookDetail(book)
                                                    }
                                                ),
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            Box {
                                                BookItemCover(book = book, modifier = Modifier.fillMaxWidth())
                                                if (book.progress > 0.005f) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.BottomEnd)
                                                            .padding(6.dp)
                                                            .clip(Capsule())
                                                            .background(Color.Black.copy(alpha = 0.62f))
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    ) {
                                                        Text(
                                                            text = "${(book.progress * 100).roundToInt()}%",
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = Color.White
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = book.title,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1A2232)
                                            )
                                            Text(
                                                text = book.author,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (isDark) Color(0xFF8C9BB5) else Color(0xFF6B768B)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // 列表视图
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 20.dp,
                                end = 20.dp,
                                top = 10.dp,
                                bottom = 108.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(filteredBooks, key = { it.id }) { book ->
                                ParticleDissolveBookBox(
                                    bookId = book.id,
                                    isDissolving = dissolvingBookId == book.id,
                                    onDissolveFinished = { onConfirmDissolveDelete(book.id) },
                                    modifier = Modifier.jiggleWhenSiblingDissolving(book.id)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(
                                                isDark = isDark,
                                                shape = RoundedRectangle(18.dp),
                                                blurDp = 16.dp,
                                                fastCardMode = true
                                            )
                                            .combinedClickable(
                                                onClick = {
                                                    haptics?.perform(HapticKind.TAP)
                                                    onOpenBook(book)
                                                },
                                                onLongClick = {
                                                    haptics?.perform(HapticKind.LONG)
                                                    onInspectBookDetail(book)
                                                }
                                            )
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        BookItemCover(
                                            book = book,
                                            cornerRadius = 8.dp,
                                            modifier = Modifier.width(56.dp)
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = book.title,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF182030)
                                            )
                                            Text(
                                                text = "${book.author} · ${book.format.ext.uppercase()} · 共 ${book.chapters.size} 章",
                                                fontSize = 12.sp,
                                                color = if (isDark) Color(0xFF93A3BE) else Color(0xFF667388)
                                            )
                                            Text(
                                                text = "已读 ${(book.progress * 100).roundToInt()}% · 累计 ${book.totalReadMinutes} 分钟",
                                                fontSize = 11.5.sp,
                                                color = appTheme.accent
                                            )
                                        }
                                        GlassIslandIconButton(
                                            icon = Icons.Outlined.MoreVert,
                                            contentDescription = "书籍详情",
                                            onClick = { onInspectBookDetail(book) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // ==================== 独立大书展示首页（与书架完全分离，持续上拉越过阈值震动后切换至书架页） ====================
                if (filteredBooks.isEmpty()) {
                    EmptyShelfPlaceholder(isDark, onImportSingleFile, onTrySampleBook)
                } else {
                    val pagerState = rememberPagerState(pageCount = { filteredBooks.size })
                    val pullScope = rememberCoroutineScope()
                    val pullThresholdPx = with(LocalDensity.current) { 140.dp.toPx() }
                    val pullOffsetPx = remember { Animatable(0f) }
                    var didTriggerThresholdHaptic by remember { mutableStateOf(false) }

                    LaunchedEffect(pagerState.currentPage) {
                        haptics?.perform(HapticKind.TICK)
                    }
                    val activeBook = filteredBooks[pagerState.currentPage.coerceIn(0, filteredBooks.lastIndex)]

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(pullThresholdPx) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        didTriggerThresholdHaptic = false
                                    },
                                    onDragCancel = {
                                        didTriggerThresholdHaptic = false
                                        pullScope.launch {
                                            pullOffsetPx.animateTo(
                                                0f,
                                                spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium)
                                            )
                                        }
                                    },
                                    onDragEnd = {
                                        val reached = pullOffsetPx.value >= pullThresholdPx
                                        didTriggerThresholdHaptic = false
                                        if (reached) {
                                            pullScope.launch { pullOffsetPx.snapTo(0f) }
                                            onToggleExpanded()
                                        } else {
                                            pullScope.launch {
                                                pullOffsetPx.animateTo(
                                                    0f,
                                                    spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium)
                                                )
                                            }
                                        }
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        // 仅响应向上持续拉动（dragAmount < 0 进入书架；已拉起时允许回退）
                                        if (dragAmount < 0f || pullOffsetPx.value > 0f) {
                                            change.consume()
                                            val next = (pullOffsetPx.value - dragAmount * 0.75f).coerceIn(0f, pullThresholdPx * 1.45f)
                                            pullScope.launch { pullOffsetPx.snapTo(next) }
                                            if (next >= pullThresholdPx && !didTriggerThresholdHaptic) {
                                                didTriggerThresholdHaptic = true
                                                haptics?.perform(HapticKind.SNAP)
                                            } else if (next < pullThresholdPx * 0.85f && didTriggerThresholdHaptic) {
                                                didTriggerThresholdHaptic = false
                                            }
                                        }
                                    }
                                )
                            }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 6.dp, bottom = 104.dp)
                                .graphicsLayer {
                                    val p = (pullOffsetPx.value / pullThresholdPx).coerceIn(0f, 1.3f)
                                    translationY = -pullOffsetPx.value * 0.36f
                                    val s = 1f - p * 0.045f
                                    scaleX = s
                                    scaleY = s
                                    alpha = (1f - p * 0.22f).coerceIn(0.65f, 1f)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceEvenly
                        ) {
                            HorizontalPager(
                                state = pagerState,
                                contentPadding = PaddingValues(horizontal = 70.dp),
                                pageSpacing = 22.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            ) { page ->
                                val item = filteredBooks[page]

                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                            val absOffset = abs(pageOffset).coerceIn(0f, 1f)
                                            val scale = 1f - absOffset * 0.15f
                                            scaleX = scale
                                            scaleY = scale
                                            alpha = 1f - absOffset * 0.35f
                                            rotationY = pageOffset * -10f
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    BookItemCover(
                                        book = item,
                                        isHeroLarge = true,
                                        cornerRadius = 22.dp,
                                        modifier = Modifier
                                            .widthIn(max = 264.dp)
                                            .fillMaxWidth()
                                            .combinedClickable(
                                                onClick = {
                                                    haptics?.perform(HapticKind.TAP)
                                                    onOpenBook(item)
                                                },
                                                onLongClick = {
                                                    haptics?.perform(HapticKind.LONG)
                                                    onInspectBookDetail(item)
                                                }
                                            )
                                    )
                                }
                            }

                            // 当前轮播书籍信息 + 阅读进度环（无「下滑查看全部藏书」文字，纯净克制）
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 28.dp, vertical = 6.dp)
                                    .liquidGlassSurface(
                                        isDark = isDark,
                                        shape = RoundedRectangle(22.dp),
                                        blurDp = 18.dp,
                                        fastCardMode = true
                                    )
                                    .clickable { onOpenBook(activeBook) }
                                    .padding(horizontal = 18.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                ReadingProgressRing(
                                    progress = activeBook.progress,
                                    isDark = isDark
                                )
                                AnimatedContent(
                                    targetState = activeBook,
                                    transitionSpec = {
                                        fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                                    },
                                    modifier = Modifier.weight(1f, fill = false),
                                    label = "heroBookMeta"
                                ) { current ->
                                    Column {
                                        Text(
                                            text = current.title,
                                            fontSize = 16.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isDark) Color(0xFFF2F6FC) else Color(0xFF172030)
                                        )
                                        Text(
                                            text = "${current.author} · 第 ${current.currentChapter + 1}/${current.chapters.size.coerceAtLeast(1)} 章",
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isDark) Color(0xFF93A3BE) else Color(0xFF647086)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (heartBurstId > 0) {
        HeartShowerOverlay(burstId = heartBurstId)
    }
    }
}

private data class FloatingHeart(
    val startXFrac: Float,
    val startYFrac: Float,
    val driftAmpDp: Float,
    val driftFreq: Float,
    val phase: Float,
    val fallSpeed: Float,
    val sizeDp: Float,
    val rotationStart: Float,
    val rotationSpeed: Float,
    val delayFrac: Float,
    val color: Color
)

@Composable
private fun HeartShowerOverlay(burstId: Int) {
    val progress = remember(burstId) { Animatable(0f) }
    val hearts = remember(burstId) {
        val rng = java.util.Random(burstId * 7919L + System.nanoTime())
        val palette = listOf(
            Color(0xFFFF4D6D),
            Color(0xFFFF758F),
            Color(0xFFFF8FA3),
            Color(0xFFFF6B9D),
            Color(0xFFFF9EBB),
            Color(0xFFFFB3C1),
            Color(0xFFFF7F7F)
        )
        List(44) {
            FloatingHeart(
                startXFrac = rng.nextFloat(),
                startYFrac = -0.06f - rng.nextFloat() * 0.25f,
                driftAmpDp = 12f + rng.nextFloat() * 28f,
                driftFreq = 1.5f + rng.nextFloat() * 2.5f,
                phase = rng.nextFloat() * 6.283f,
                fallSpeed = 0.85f + rng.nextFloat() * 0.65f,
                sizeDp = 12f + rng.nextFloat() * 18f,
                rotationStart = (rng.nextFloat() - 0.5f) * 40f,
                rotationSpeed = (rng.nextFloat() - 0.5f) * 90f,
                delayFrac = rng.nextFloat() * 0.28f,
                color = palette[rng.nextInt(palette.size)]
            )
        }
    }
    val heartPath = remember { androidx.compose.ui.graphics.Path() }

    LaunchedEffect(burstId) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2500, easing = androidx.compose.animation.core.LinearEasing)
        )
    }

    if (progress.value >= 1f) return

    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val tGlobal = progress.value
        hearts.forEach { heart ->
            val localT = ((tGlobal - heart.delayFrac) / (1f - heart.delayFrac)).coerceIn(0f, 1f)
            if (localT <= 0f || localT >= 1f) return@forEach
            val alpha = when {
                localT < 0.12f -> localT / 0.12f
                localT > 0.72f -> (1f - localT) / 0.28f
                else -> 1f
            }.coerceIn(0f, 1f) * 0.92f
            val s = heart.sizeDp.dp.toPx() * (0.85f + 0.25f * kotlin.math.sin(localT * 3.14159f))
            val cx = heart.startXFrac * w +
                kotlin.math.sin(localT * heart.driftFreq * 3.14159f + heart.phase) * heart.driftAmpDp.dp.toPx()
            val cy = (heart.startYFrac + localT * 1.25f * heart.fallSpeed) * h
            val deg = heart.rotationStart + localT * heart.rotationSpeed

            heartPath.reset()
            heartPath.moveTo(0f, s * 0.35f)
            heartPath.cubicTo(-s * 0.55f, -s * 0.05f, -s * 0.55f, -s * 0.60f, 0f, -s * 0.22f)
            heartPath.cubicTo(s * 0.55f, -s * 0.60f, s * 0.55f, -s * 0.05f, 0f, s * 0.35f)
            heartPath.close()

            with(drawContext.canvas) {
                save()
                translate(cx, cy)
                rotate(deg)
                drawPath(
                    path = heartPath,
                    color = heart.color.copy(alpha = alpha)
                )
                restore()
            }
        }
    }
}
@Composable
private fun ReadingProgressRing(
    progress: Float,
    isDark: Boolean
) {
    val animProg by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = BiliPaiGlassSprings.settle(),
        label = "ringProg"
    )
    val accent = LocalAppTheme.current.accent
    Box(
        modifier = Modifier.size(46.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            drawArc(
                color = accent.copy(alpha = 0.16f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * animProg,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        Text(
            text = "${(animProg * 100).roundToInt()}%",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (isDark) Color(0xFFEAF0FC) else Color(0xFF1D2638)
        )
    }
}

@Composable
private fun EmptyShelfPlaceholder(
    isDark: Boolean,
    onImport: () -> Unit,
    onTrySample: () -> Unit = {}
) {
    val accent = LocalAppTheme.current.accent
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 96.dp, start = 24.dp, end = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                sizeDp = 76.dp,
                pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.IDLE
            )
            Text(
                text = "书架空空如也",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) Color(0xFFDCE5F5) else Color(0xFF2A3448)
            )
            Text(
                text = "支持 EPUB / TXT / PDF / MOBI / AZW3 / DOCX 等 14 种格式",
                fontSize = 12.5.sp,
                color = Color.Gray
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(accent)
                        .clickable(onClick = onImport)
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    Text("一键导入本地书", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
                Box(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(accent.copy(alpha = if (isDark) 0.18f else 0.11f))
                        .border(0.8.dp, accent.copy(alpha = 0.35f), Capsule())
                        .clickable(onClick = onTrySample)
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text("试读示例短篇", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = accent)
                }
            }
            Text(
                text = "内置公版古典散文节选，可立刻体验排版、精读与 AI 梳理",
                fontSize = 11.sp,
                color = Color.Gray.copy(alpha = 0.85f)
            )
        }
    }
}

/**
 * 规格 1.5 & 二：书籍详情全屏抽屉页（编辑书名作者、换封面图/恢复/自动取色、查看全书思维导图、触发粒子消散删除）
 */
@Composable
fun BookDetailFullSheet(
    visible: Boolean,
    book: BookItem?,
    onDismiss: () -> Unit,
    onOpenRead: (BookItem) -> Unit,
    onOpenBookMindMap: (BookItem) -> Unit,
    onOpenBookReview: (BookItem) -> Unit = {},
    onSaveMeta: (bookId: String, newTitle: String, newAuthor: String) -> Unit,
    onPickNewCoverImage: (bookId: String) -> Unit,
    onRestoreDefaultCover: (bookId: String) -> Unit,
    onCycleCoverPalette: (bookId: String) -> Unit,
    onTriggerDeleteWithDissolve: (bookId: String) -> Unit,
    onEnrichMetadataFromWeb: (bookId: String) -> Unit = {},
    isCheckingWebNovelUpdate: Boolean = false,
    onCheckWebNovelUpdate: (BookItem) -> Unit = {}
) {
    if (book == null) return
    val isDark = LocalIsDarkGlass.current
    var titleDraft by remember(book.id, book.title) { mutableStateOf(book.title) }
    var authorDraft by remember(book.id, book.author) { mutableStateOf(book.author) }
    var editingMeta by remember(book.id) { mutableStateOf(false) }
    val hasCustomCover = book.coverImagePath != book.defaultCoverImagePath || book.customCoverColorArgb != null
    val formattedWordCount = remember(book.totalChars) {
        when {
            book.totalChars >= 10_000L -> "%.1f 万字".format(book.totalChars / 10_000f)
            book.totalChars > 0L -> "${book.totalChars} 字"
            else -> ""
        }
    }
    val metaSubtitle = buildString {
        append(book.format.ext.uppercase())
        append(" · 共 ${book.chapters.size} 章")
        if (formattedWordCount.isNotEmpty()) append(" · $formattedWordCount")
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "藏书详情",
        subtitle = metaSubtitle,
        fullHeightFraction = 0.92f,
        onDismiss = onDismiss,
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(Capsule())
                        .background(Color(0xFFEF4444).copy(alpha = 0.14f))
                        .clickable {
                            onDismiss()
                            onTriggerDeleteWithDissolve(book.id)
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("删除藏书", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFEF4444))
                }
                Box(
                    modifier = Modifier
                        .weight(1.4f)
                        .clip(Capsule())
                        .background(LocalAppTheme.current.accent)
                        .clickable {
                            onSaveMeta(book.id, titleDraft.trim().ifBlank { book.title }, authorDraft.trim().ifBlank { book.author })
                            onDismiss()
                            onOpenRead(book)
                        }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("立即阅读", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            BookItemCover(
                book = book.copy(title = titleDraft.ifBlank { book.title }, author = authorDraft.ifBlank { book.author }),
                isHeroLarge = true,
                cornerRadius = 16.dp,
                modifier = Modifier.width(156.dp)
            )

            // 封面换图 / 联网补全 / 自动配色 / 按需显示恢复默认（避免默认封面时多余按钮拥挤）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DetailActionChip("更换封面", isDark, compact = hasCustomCover) { onPickNewCoverImage(book.id) }
                DetailActionChip("联网补全", isDark, compact = hasCustomCover) { onEnrichMetadataFromWeb(book.id) }
                DetailActionChip("换封面色", isDark, compact = hasCustomCover) { onCycleCoverPalette(book.id) }
                if (hasCustomCover) {
                    DetailActionChip("恢复原封面", isDark, compact = true) { onRestoreDefaultCover(book.id) }
                }
            }

            // 全书 AI 思维导图入口（配色随主题统一）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(18.dp))
                    .background(LocalAppTheme.current.accent.copy(alpha = if (isDark) 0.16f else 0.09f))
                    .border(0.75.dp, LocalAppTheme.current.accent.copy(alpha = if (isDark) 0.30f else 0.20f), RoundedRectangle(18.dp))
                    .clickable {
                        onDismiss()
                        onOpenBookMindMap(book)
                    }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = LocalAppTheme.current.accent
                    )
                    Text(
                        text = "全书 AI 思维导图与脉络",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFF3F7FF) else Color(0xFF1E1A16)
                    )
                }
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
            }

            // 我的读后感 / 短评草稿入口（联动本书划线与摘要）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(18.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
                    .border(
                        0.75.dp,
                        if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f),
                        RoundedRectangle(18.dp)
                    )
                    .clickable {
                        onDismiss()
                        onOpenBookReview(book)
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.EditNote,
                        contentDescription = null,
                        tint = LocalAppTheme.current.accent
                    )
                    Column {
                        Text(
                            text = "我的读后感草稿",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1E1A16)
                        )
                        Text(
                            text = "根据你的划线与已读摘要整理成随笔",
                            fontSize = 11.5.sp,
                            color = Color.Gray
                        )
                    }
                }
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
            }

            // 网文专属：一键检查最新章节追更
            if (book.isWebNovel) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(18.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
                        .border(
                            0.75.dp,
                            if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f),
                            RoundedRectangle(18.dp)
                        )
                        .clickable(enabled = !isCheckingWebNovelUpdate) {
                            onCheckWebNovelUpdate(book)
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudSync,
                            contentDescription = null,
                            tint = LocalAppTheme.current.accent
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isCheckingWebNovelUpdate) "正在检查网文更新…" else "检查网文追更",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1E1A16)
                            )
                            Text(
                                text = book.webNovelLatestChapter.ifBlank { "当前共 ${book.chapters.size} 章 · 点击同步最新目录" },
                                fontSize = 11.5.sp,
                                color = Color.Gray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
                }
            }

            // 书名与作者信息（默认紧凑展示，点击展开编辑，避免低频表单常驻占屏）
            val isMetaModified = titleDraft.trim() != book.title.trim() || authorDraft.trim() != book.author.trim()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(18.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
                    .border(
                        0.75.dp,
                        if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f),
                        RoundedRectangle(18.dp)
                    )
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { editingMeta = !editingMeta },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "书名与作者",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1E1A16)
                        )
                        Text(
                            text = "${titleDraft.ifBlank { book.title }} · ${authorDraft.ifBlank { book.author }}",
                            fontSize = 12.sp,
                            color = Color.Gray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (editingMeta) "收起" else "编辑",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LocalAppTheme.current.accent,
                        modifier = Modifier
                            .clip(Capsule())
                            .background(LocalAppTheme.current.accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                if (editingMeta) {
                    TextField(
                        value = titleDraft,
                        onValueChange = { titleDraft = it },
                        label = { Text("书名") },
                        singleLine = true,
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
                    TextField(
                        value = authorDraft,
                        onValueChange = { authorDraft = it },
                        label = { Text("作者") },
                        singleLine = true,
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
                    if (isMetaModified) {
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(LocalAppTheme.current.accent)
                                .clickable {
                                    onSaveMeta(
                                        book.id,
                                        titleDraft.trim().ifBlank { book.title },
                                        authorDraft.trim().ifBlank { book.author }
                                    )
                                    editingMeta = false
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text("保存修改", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailActionChip(
    text: String,
    isDark: Boolean,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(Capsule())
            .background(if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = if (compact) 11.5.sp else 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            color = if (isDark) Color(0xFFE2EAF8) else Color(0xFF212B3D)
        )
    }
}
