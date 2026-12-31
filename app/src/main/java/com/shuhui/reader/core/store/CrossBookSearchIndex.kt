package com.shuhui.reader.core.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.Immutable
import com.shuhui.reader.core.model.BookItem
import com.shuhui.reader.core.model.BookmarkEntry
import com.shuhui.reader.core.reader.ReadingIrParser

enum class CrossBookSearchScope(val label: String) {
    READ_AND_NOTES("已读+笔记"),
    ALL_SHELF("全书架正文"),
    NOTES_ONLY("仅划线笔记")
}

@Immutable
data class CrossBookHit(
    val bookId: String,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val sourceType: String, // MARK | NOTE | SUMMARY | CARD | BODY
    val snippet: String,
    val score: Double,
    val paragraphIndex: Int = 0
) {
    val sourceBadge: String
        get() = when (sourceType) {
            "NOTE" -> "AI笔记"
            "MARK" -> "划线"
            "CARD" -> "卡片"
            "SUMMARY" -> "梳理"
            else -> "原文"
        }
}

/**
 * 基于 Android 系统原生 SQLite FTS5 的零额外依赖跨书全文倒排索引引擎：
 * - 使用 CJK 2-gram + 英文词预分词，解决 SQLite 默认 unicode61 不切连续中文的问题，百本书依然毫秒级召回
 * - 四层内容统一索引：L1 我的划线与 AI 笔记 > L2 AI 梳理/卡片/脉络/导图 > L3 原书 .dat 章节正文切片
 * - 支持防剧透（按每本书 currentChapter 截断）与强制跨书多样性配额（每书上限 3 条，防单书霸屏）
 * - 极少数定制 ROM 若关闭 FTS5 模块，自动无缝回退普通表检索，永不崩溃
 */
class CrossBookSearchIndex(context: Context) {

    companion object {
        private const val DB_NAME = "shuhui_crossbook_fts_v1.db"
        private const val DB_VERSION = 2

        private val STOP_WORDS = setOf(
            "什么", "怎么", "如何", "为什么", "哪些", "哪本", "哪几", "几本", "这几", "书架",
            "书里", "书中", "一下", "一个", "一些", "关于", "对于", "看待", "看法", "观点",
            "不同", "相同", "区别", "联系", "对比", "比较", "总结", "梳理", "帮我", "请问",
            "可以", "是否", "有没有", "还有", "以及", "或者", "但是", "因为", "所以", "如果",
            "我们", "他们", "她们", "自己", "东西", "地方", "时候", "觉得", "认为", "提到",
            "the", "and", "for", "that", "with", "this", "from", "are", "was", "were", "have", "about"
        )

        /**
         * 将中文连续字符补全 2-gram token，同时保留英文小写单词，供 FTS5 高效倒排检索
         */
        fun tokenizeForFts(raw: String): String {
            if (raw.isBlank()) return ""
            val sb = StringBuilder(raw.length * 2)
            val cjkRun = StringBuilder()
            val latinRun = StringBuilder()

            fun flushCjk() {
                if (cjkRun.isEmpty()) return
                val s = cjkRun.toString()
                if (s.length == 1) {
                    sb.append(s).append(' ')
                } else {
                    for (i in 0 until s.length - 1) {
                        sb.append(s[i]).append(s[i + 1]).append(' ')
                    }
                }
                cjkRun.setLength(0)
            }

            fun flushLatin() {
                if (latinRun.isEmpty()) return
                val w = latinRun.toString().lowercase()
                if (w.length >= 2) sb.append(w).append(' ')
                latinRun.setLength(0)
            }

            for (ch in raw) {
                when {
                    ch.code in 0x4E00..0x9FFF -> {
                        flushLatin()
                        cjkRun.append(ch)
                    }
                    ch.isLetterOrDigit() -> {
                        flushCjk()
                        latinRun.append(ch)
                    }
                    else -> {
                        flushCjk()
                        flushLatin()
                    }
                }
            }
            flushCjk()
            flushLatin()
            return sb.toString().trim()
        }

        /**
         * 本地零网络中文查询切词兜底（去停用词 + 标点分句 + 中文 2-gram + 英文词）
         */
        fun extractLocalQueryTerms(query: String): List<String> {
            val clean = query.trim()
            if (clean.isEmpty()) return emptyList()
            val result = LinkedHashSet<String>()

            // 1. 先按标点/空白/常见虚词拆分短语
            val splitRegex = Regex("""[\s，。？?!！、,./：:；;“”"'（）()《》\[\]【】的了呢吗呀吧啊和与及或对在里中是怎么如何什么哪些关于看法观点对比区别]+""")
            val chunks = clean.split(splitRegex).map { it.trim() }.filter { it.isNotEmpty() }
            for (chunk in chunks) {
                val lower = chunk.lowercase()
                if (lower in STOP_WORDS) continue
                if (chunk.length in 2..6) {
                    result.add(chunk)
                }
                // 对较长中文连续段再切 2-gram（过滤停用词）
                val cjkOnly = chunk.filter { it.code in 0x4E00..0x9FFF }
                if (cjkOnly.length >= 3) {
                    for (i in 0 until cjkOnly.length - 1) {
                        val bg = cjkOnly.substring(i, i + 2)
                        if (bg !in STOP_WORDS) result.add(bg)
                    }
                }
                // 英文词提取
                Regex("""[A-Za-z0-9]{2,}""").findAll(lower).forEach { m ->
                    if (m.value !in STOP_WORDS) result.add(m.value)
                }
            }

            if (result.isEmpty()) {
                val fallback = clean.replace(Regex("""[\s，。？?!！、,./]+"""), "")
                if (fallback.length >= 2) {
                    result.add(fallback.take(4))
                    for (i in 0 until minOf(fallback.length - 1, 6)) {
                        result.add(fallback.substring(i, i + 2))
                    }
                } else if (fallback.isNotEmpty()) {
                    result.add(fallback)
                }
            }
            return result.take(12)
        }
    }

    private val dbLock = Any()
    private val helper = IndexDbHelper(context.applicationContext)

    private class IndexDbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        @Volatile
        var fts5Available: Boolean = true

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS indexed_books (
                    book_id TEXT PRIMARY KEY,
                    chapter_count INTEGER NOT NULL DEFAULT 0,
                    total_chars INTEGER NOT NULL DEFAULT 0,
                    indexed_at INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS chunks_plain (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    book_id TEXT NOT NULL,
                    book_title TEXT NOT NULL,
                    source_type TEXT NOT NULL,
                    chapter_index INTEGER NOT NULL,
                    chapter_title TEXT NOT NULL,
                    paragraph_index INTEGER NOT NULL DEFAULT 0,
                    snippet TEXT NOT NULL,
                    tokens TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_chunks_book_src ON chunks_plain(book_id, source_type)")
            fts5Available = runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS chunks_fts USING fts5(
                        book_id UNINDEXED,
                        book_title,
                        source_type UNINDEXED,
                        chapter_index UNINDEXED,
                        chapter_title UNINDEXED,
                        paragraph_index UNINDEXED,
                        snippet UNINDEXED,
                        tokens,
                        tokenize='unicode61'
                    )
                    """.trimIndent()
                )
                true
            }.getOrDefault(false)
        }

        override fun onOpen(db: SQLiteDatabase) {
            super.onOpen(db)
            fts5Available = runCatching {
                db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='chunks_fts'", null).use { c ->
                    c.moveToFirst()
                }
            }.getOrDefault(false)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // 索引表为纯派生缓存，结构升级直接重建即可，零用户数据损失
            runCatching { db.execSQL("DROP TABLE IF EXISTS chunks_fts") }
            runCatching { db.execSQL("DROP TABLE IF EXISTS chunks_plain") }
            runCatching { db.execSQL("DROP TABLE IF EXISTS indexed_books") }
            onCreate(db)
        }
    }

    /**
     * 删书时同步清理 SQLite 索引
     */
    fun removeBook(bookId: String) = synchronized(dbLock) {
        runCatching {
            val db = helper.writableDatabase
            db.delete("indexed_books", "book_id = ?", arrayOf(bookId))
            db.delete("chunks_plain", "book_id = ?", arrayOf(bookId))
            if (helper.fts5Available) {
                db.delete("chunks_fts", "book_id = ?", arrayOf(bookId))
            }
        }
    }

    /**
     * 增量索引书架全部书籍的正文切片（已建过索引且章节未变的书 0ms 直接跳过）
     */
    fun ensureBodyIndexed(books: List<BookItem>, storage: ShuHuiStorage) = synchronized(dbLock) {
        if (books.isEmpty()) return@synchronized
        val db = runCatching { helper.writableDatabase }.getOrNull() ?: return@synchronized
        val existingMeta = HashMap<String, Pair<Int, Long>>()
        runCatching {
            db.rawQuery("SELECT book_id, chapter_count, total_chars FROM indexed_books", null).use { c ->
                while (c.moveToNext()) {
                    existingMeta[c.getString(0)] = c.getInt(1) to c.getLong(2)
                }
            }
        }

        val currentBookIds = books.map { it.id }.toHashSet()
        // 清理已从书架删除的孤儿索引
        existingMeta.keys.filter { it !in currentBookIds }.forEach { staleId ->
            removeBookInternal(db, staleId)
        }

        for (book in books) {
            if (book.isFixedLayout || book.chapters.isEmpty()) continue
            val prev = existingMeta[book.id]
            if (prev != null && prev.first == book.chapters.size && prev.second == book.totalChars) {
                continue
            }
            indexSingleBookBodyInternal(db, book, storage)
        }
    }

    private fun removeBookInternal(db: SQLiteDatabase, bookId: String) {
        db.delete("indexed_books", "book_id = ?", arrayOf(bookId))
        db.delete("chunks_plain", "book_id = ?", arrayOf(bookId))
        if (helper.fts5Available) {
            db.delete("chunks_fts", "book_id = ?", arrayOf(bookId))
        }
    }

    private fun indexSingleBookBodyInternal(db: SQLiteDatabase, book: BookItem, storage: ShuHuiStorage) {
        db.beginTransaction()
        try {
            db.delete("chunks_plain", "book_id = ? AND source_type = 'BODY'", arrayOf(book.id))
            if (helper.fts5Available) {
                db.delete("chunks_fts", "book_id = ? AND source_type = 'BODY'", arrayOf(book.id))
            }

            // 单书最多索引 160 章（覆盖绝大多数实体书与长篇）；每章最多切片 10000 字，按 ~340 字自然段切块
            val maxChaptersToIndex = minOf(book.chapters.size, 160)
            val titleTokens = tokenizeForFts(book.title)
            for (chIdx in 0 until maxChaptersToIndex) {
                val ref = book.chapters[chIdx]
                if (ref.byteLength <= 0) continue
                val rawText = storage.readChapterText(book.id, ref.byteOffset, ref.byteLength)
                if (rawText.length < 12) continue
                val cleanText = ReadingIrParser.stripMarkers(rawText).take(10_000)
                val chunks = splitBodyIntoChunks(cleanText, chunkSize = 340, maxChunks = 24)
                for ((paraIdx, chunk) in chunks) {
                    insertChunkRow(
                        db = db,
                        bookId = book.id,
                        bookTitle = book.title,
                        sourceType = "BODY",
                        chapterIndex = chIdx,
                        chapterTitle = ref.title,
                        paragraphIndex = paraIdx,
                        snippet = chunk,
                        tokens = "$titleTokens ${tokenizeForFts(chunk)}"
                    )
                }
            }

            val metaCv = ContentValues().apply {
                put("book_id", book.id)
                put("chapter_count", book.chapters.size)
                put("total_chars", book.totalChars)
                put("indexed_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("indexed_books", null, metaCv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } catch (_: Throwable) {
        } finally {
            db.endTransaction()
        }
    }

    private fun splitBodyIntoChunks(text: String, chunkSize: Int, maxChunks: Int): List<Pair<Int, String>> {
        val rawParas = text.split(Regex("\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (rawParas.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Int, String>>()
        val buf = StringBuilder()
        var chunkStartPara = 0
        for ((idx, p) in rawParas.withIndex()) {
            if (p.length < 8) continue
            if (out.size >= maxChunks) break
            if (buf.isEmpty()) chunkStartPara = idx
            if (buf.length + p.length + 1 > chunkSize && buf.isNotEmpty()) {
                out.add(chunkStartPara to buf.toString().trim().take(360))
                buf.setLength(0)
                chunkStartPara = idx
            }
            if (buf.isNotEmpty()) buf.append(' ')
            buf.append(p)
            if (buf.length >= chunkSize) {
                out.add(chunkStartPara to buf.toString().trim().take(360))
                buf.setLength(0)
            }
        }
        if (buf.isNotEmpty() && out.size < maxChunks) {
            out.add(chunkStartPara to buf.toString().trim().take(360))
        }
        return out
    }

    private fun insertChunkRow(
        db: SQLiteDatabase,
        bookId: String,
        bookTitle: String,
        sourceType: String,
        chapterIndex: Int,
        chapterTitle: String,
        paragraphIndex: Int,
        snippet: String,
        tokens: String
    ) {
        val cv = ContentValues().apply {
            put("book_id", bookId)
            put("book_title", bookTitle)
            put("source_type", sourceType)
            put("chapter_index", chapterIndex)
            put("chapter_title", chapterTitle)
            put("paragraph_index", paragraphIndex)
            put("snippet", snippet)
            put("tokens", tokens)
        }
        if (helper.fts5Available) {
            db.insert("chunks_fts", null, cv)
        } else {
            db.insert("chunks_plain", null, cv)
        }
    }

    /**
     * 四层联合召回 + FTS5 正文毫秒级检索 + 防剧透截断 + 跨书多样性配额（每书上限 3 条）
     */
    fun searchCrossBook(
        books: List<BookItem>,
        marks: List<BookmarkEntry>,
        storage: ShuHuiStorage,
        queryTerms: List<String>,
        mentionedBookNames: List<String>,
        scope: CrossBookSearchScope,
        maxTotalHits: Int = 12,
        maxPerBook: Int = 3
    ): List<CrossBookHit> {
        if (books.isEmpty()) return emptyList()
        val cleanTerms = queryTerms.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().take(16)
        val cleanBooks = mentionedBookNames.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (cleanTerms.isEmpty() && cleanBooks.isEmpty()) return emptyList()

        val booksById = books.associateBy { it.id }
        val candidates = ArrayList<CrossBookHit>()

        fun scoreText(text: String, bookTitle: String, baseMultiplier: Double): Double {
            val lowerText = text.lowercase()
            val lowerTitle = bookTitle.lowercase()
            var termHits = 0
            var exactLongHits = 0
            for (t in cleanTerms) {
                if (lowerText.contains(t) || lowerTitle.contains(t)) {
                    termHits++
                    if (t.length >= 2 && lowerText.contains(t)) exactLongHits++
                }
            }
            val mentionedBonus = if (cleanBooks.any { lowerTitle.contains(it) || it.contains(lowerTitle) }) 2.5 else 0.0
            if (termHits == 0 && mentionedBonus == 0.0) return 0.0
            return (termHits * 1.4 + exactLongHits * 0.8 + mentionedBonus) * baseMultiplier
        }

        // ==================== L1：我的划线、书签与 AI 笔记（最高权重 2.2x） ====================
        for (bm in marks) {
            val bk = booksById[bm.bookId] ?: continue
            val combined = "${bm.noteTitle} ${bm.quoteText}".trim()
            if (combined.length < 2) continue
            val sc = scoreText(combined, bk.title, baseMultiplier = if (bm.isAiNote) 2.3 else 2.1)
            if (sc > 0.0) {
                val prefix = if (bm.isAiNote && bm.noteTitle.isNotBlank()) "【${bm.noteTitle}】" else ""
                candidates.add(
                    CrossBookHit(
                        bookId = bk.id,
                        bookTitle = bk.title,
                        chapterIndex = bm.chapterIndex.coerceIn(0, (bk.chapters.size - 1).coerceAtLeast(0)),
                        chapterTitle = bm.chapterTitle.ifBlank { bk.chapters.getOrNull(bm.chapterIndex)?.title ?: "第 ${bm.chapterIndex + 1} 章" },
                        sourceType = if (bm.isAiNote) "NOTE" else "MARK",
                        snippet = (prefix + bm.quoteText.trim()).take(240),
                        score = sc
                    )
                )
            }
        }

        // ==================== L2：本地已缓存 AI 梳理全字段（摘要 + 卡片 + 金句 + 脉络 + 导图，权重 1.5x） ====================
        if (scope != CrossBookSearchScope.NOTES_ONLY) {
            for (bk in books) {
                val archive = storage.loadBookAiArchive(bk.id)
                for (rec in archive.values) {
                    val chIdx = if (rec.key.startsWith("ch_")) {
                        rec.key.removePrefix("ch_").toIntOrNull() ?: 0
                    } else 0
                    // 防剧透：在「已读+笔记」模式下不检索超出当前进度的章节 AI 梳理
                    if (scope == CrossBookSearchScope.READ_AND_NOTES &&
                        rec.key.startsWith("ch_") &&
                        chIdx > bk.currentChapter
                    ) {
                        continue
                    }

                    val summaryText = "${rec.headline}：${rec.summary}".trim()
                    val sumScore = scoreText(summaryText, bk.title, baseMultiplier = 1.55)
                    if (sumScore > 0.0) {
                        candidates.add(
                            CrossBookHit(
                                bookId = bk.id,
                                bookTitle = bk.title,
                                chapterIndex = chIdx.coerceIn(0, (bk.chapters.size - 1).coerceAtLeast(0)),
                                chapterTitle = rec.title.ifBlank { "全书梳理" },
                                sourceType = "SUMMARY",
                                snippet = summaryText.take(240),
                                score = sumScore
                            )
                        )
                    }

                    for (card in rec.cards) {
                        val cardText = buildString {
                            append(card.title).append("：").append(card.body)
                            if (card.quote.isNotBlank()) append("「").append(card.quote).append("」")
                        }
                        val cardScore = scoreText(cardText, bk.title, baseMultiplier = 1.65)
                        if (cardScore > 0.0) {
                            candidates.add(
                                CrossBookHit(
                                    bookId = bk.id,
                                    bookTitle = bk.title,
                                    chapterIndex = chIdx.coerceIn(0, (bk.chapters.size - 1).coerceAtLeast(0)),
                                    chapterTitle = rec.title.ifBlank { "全书梳理" },
                                    sourceType = "CARD",
                                    snippet = cardText.take(240),
                                    score = cardScore
                                )
                            )
                        }
                    }

                    for (step in rec.flow) {
                        val stepText = "${step.title}：${step.detail}"
                        val stepScore = scoreText(stepText, bk.title, baseMultiplier = 1.35)
                        if (stepScore > 0.0) {
                            candidates.add(
                                CrossBookHit(
                                    bookId = bk.id,
                                    bookTitle = bk.title,
                                    chapterIndex = chIdx.coerceIn(0, (bk.chapters.size - 1).coerceAtLeast(0)),
                                    chapterTitle = rec.title.ifBlank { "全书梳理" },
                                    sourceType = "SUMMARY",
                                    snippet = stepText.take(220),
                                    score = stepScore
                                )
                            )
                        }
                    }
                }
            }
        }

        // ==================== L3：SQLite FTS5 原书正文倒排检索（毫秒级覆盖未划线/未梳理书籍） ====================
        if (scope != CrossBookSearchScope.NOTES_ONLY) {
            ensureBodyIndexed(books, storage)
            val ftsHits = queryBodyIndex(booksById, cleanTerms, cleanBooks, scope)
            candidates.addAll(ftsHits)
        }

        if (candidates.isEmpty()) return emptyList()

        // 按分值降序去重，并执行「跨书多样性配额」（默认每书最多 3 条，若仅 1 本书命中则放宽至 6 条）
        val deduped = candidates
            .sortedByDescending { it.score }
            .distinctBy { "${it.bookId}|${it.chapterIndex}|${it.snippet.take(36)}" }

        val distinctBookCount = deduped.map { it.bookId }.distinct().size
        val effectiveCapPerBook = if (distinctBookCount <= 1) maxOf(maxPerBook, 6) else maxPerBook

        val perBookCount = HashMap<String, Int>()
        val selected = ArrayList<CrossBookHit>(maxTotalHits)
        for (hit in deduped) {
            val used = perBookCount[hit.bookId] ?: 0
            if (used >= effectiveCapPerBook) continue
            selected.add(hit)
            perBookCount[hit.bookId] = used + 1
            if (selected.size >= maxTotalHits) break
        }
        return selected
    }

    private fun queryBodyIndex(
        booksById: Map<String, BookItem>,
        terms: List<String>,
        mentionedBookNames: List<String>,
        scope: CrossBookSearchScope
    ): List<CrossBookHit> = synchronized(dbLock) {
        val db = runCatching { helper.readableDatabase }.getOrNull() ?: return emptyList()
        val ftsTokens = (terms + mentionedBookNames)
            .flatMap { tokenizeForFts(it).split(' ') }
            .map { it.replace(Regex("[^\\p{L}\\p{N}]"), "") }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(18)
        if (ftsTokens.isEmpty()) return emptyList()

        val out = ArrayList<CrossBookHit>()
        if (helper.fts5Available) {
            val matchExpr = ftsTokens.joinToString(" OR ") { "\"$it\"" }
            runCatching {
                val sql = """
                    SELECT book_id, book_title, source_type, chapter_index, chapter_title, paragraph_index, snippet, bm25(chunks_fts) AS rank_score
                    FROM chunks_fts
                    WHERE chunks_fts MATCH ?
                    ORDER BY rank_score ASC
                    LIMIT 64
                """.trimIndent()
                db.rawQuery(sql, arrayOf(matchExpr)).use { c ->
                    while (c.moveToNext()) {
                        val bookId = c.getString(0)
                        val bk = booksById[bookId] ?: continue
                        val chIdx = c.getInt(3)
                        if (scope == CrossBookSearchScope.READ_AND_NOTES &&
                            !isChapterAllowedInReadScope(bk, chIdx)
                        ) {
                            continue
                        }
                        val paraIdx = c.getInt(5).coerceAtLeast(0)
                        val snippet = c.getString(6)
                        val bm25Raw = c.getDouble(7) // FTS5 bm25 越小（越负）相关性越高
                        val lowerSnippet = snippet.lowercase()
                        val termMatchCount = terms.count { lowerSnippet.contains(it) }
                        val titleBonus = if (mentionedBookNames.any { bk.title.lowercase().contains(it) }) 2.0 else 0.0
                        val finalScore = (termMatchCount * 1.25 + titleBonus + (-bm25Raw).coerceIn(0.1, 6.0) * 0.35)
                        if (termMatchCount > 0 || titleBonus > 0.0) {
                            out.add(
                                CrossBookHit(
                                    bookId = bookId,
                                    bookTitle = bk.title,
                                    chapterIndex = chIdx.coerceIn(0, (bk.chapters.size - 1).coerceAtLeast(0)),
                                    chapterTitle = c.getString(4),
                                    sourceType = "BODY",
                                    snippet = extractFocusedWindow(snippet, terms, maxLen = 220),
                                    score = finalScore,
                                    paragraphIndex = paraIdx
                                )
                            )
                        }
                    }
                }
            }
        } else {
            // 极少数无 FTS5 设备回退普通表 LIKE 查询
            val topTerms = terms.take(5)
            if (topTerms.isEmpty()) return emptyList()
            val whereClause = topTerms.joinToString(" OR ") { "snippet LIKE ?" }
            val args = topTerms.map { "%$it%" }.toTypedArray()
            runCatching {
                db.rawQuery(
                    "SELECT book_id, book_title, source_type, chapter_index, chapter_title, paragraph_index, snippet FROM chunks_plain WHERE $whereClause LIMIT 48",
                    args
                ).use { c ->
                    while (c.moveToNext()) {
                        val bookId = c.getString(0)
                        val bk = booksById[bookId] ?: continue
                        val chIdx = c.getInt(3)
                        if (scope == CrossBookSearchScope.READ_AND_NOTES &&
                            !isChapterAllowedInReadScope(bk, chIdx)
                        ) continue
                        val paraIdx = c.getInt(5).coerceAtLeast(0)
                        val snippet = c.getString(6)
                        val lower = snippet.lowercase()
                        val hits = terms.count { lower.contains(it) }
                        if (hits > 0) {
                            out.add(
                                CrossBookHit(
                                    bookId = bookId,
                                    bookTitle = bk.title,
                                    chapterIndex = chIdx.coerceIn(0, (bk.chapters.size - 1).coerceAtLeast(0)),
                                    chapterTitle = c.getString(4),
                                    sourceType = "BODY",
                                    snippet = extractFocusedWindow(snippet, terms, maxLen = 220),
                                    score = hits * 1.2,
                                    paragraphIndex = paraIdx
                                )
                            )
                        }
                    }
                }
            }
        }
        return out
    }

    /**
     * 防剧透规则：已开读的书只查 <= currentChapter；刚导入还没翻开（currentChapter==0 且 progress<0.02）的书仅允许查序章/前 2 章防止剧透结局
     */
    private fun isChapterAllowedInReadScope(book: BookItem, chapterIndex: Int): Boolean {
        val maxAllowed = if (book.currentChapter == 0 && book.progress < 0.02f) 1 else book.currentChapter
        return chapterIndex <= maxAllowed
    }

    private fun extractFocusedWindow(text: String, terms: List<String>, maxLen: Int): String {
        if (text.length <= maxLen) return text
        val lower = text.lowercase()
        val firstPos = terms.mapNotNull { t -> lower.indexOf(t).takeIf { it >= 0 } }.minOrNull() ?: 0
        val start = (firstPos - 48).coerceAtLeast(0)
        val end = (start + maxLen).coerceAtMost(text.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < text.length) "…" else ""
        return prefix + text.substring(start, end).trim() + suffix
    }
}
