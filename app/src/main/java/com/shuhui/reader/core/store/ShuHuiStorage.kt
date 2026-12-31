package com.shuhui.reader.core.store

import android.content.Context
import android.util.LruCache
import com.shuhui.reader.core.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 正文随机偏移存储 + GZIP 压缩 AI 缓存（单书章节 LRU 30）+ 持久化仓库
 * 完整覆盖规格书第三节与 4.3 节：
 * - 按书籍 ID + 偏移 + 长度随机读取章节正文（RandomAccessFile，支持 150MB 巨著零卡顿）
 * - 删书时彻底清掉目录、AI 缓存、页面缓存、正文、封面、导入暂存与老 DOC 数据
 * - 本地持久化 books[], marks{}, days{}, awards{}, rankAi{}, ai{}, prefs{}, sort, list
 */
class ShuHuiStorage(private val context: Context) {

    companion object {
        // 进程级锁：防止前台 ViewModel 与后台定时备份 Receiver 各自持有 ShuHuiStorage 实例并发写盘互相踩踏
        private val STATE_LOCK = Any()
        private val FILE_IO_LOCK = Any()
        private val TMP_SEQ = java.util.concurrent.atomic.AtomicLong(0L)
    }

    private val rootDir = File(context.filesDir, "shuhui").apply { mkdirs() }
    private val contentDir = File(rootDir, "books_content").apply { mkdirs() }
    private val coversDir = File(rootDir, "covers").apply { mkdirs() }
    private val sourceDir = File(rootDir, "sources").apply { mkdirs() }
    private val aiCacheDir = File(rootDir, "ai_cache").apply { mkdirs() }
    private val pageCacheDir = File(rootDir, "pages_cache").apply { mkdirs() }
    private val tempImportDir = File(rootDir, "import_tmp").apply { mkdirs() }
    private val legacyDocDir = File(rootDir, "doc_legacy").apply { mkdirs() }
    private val stateFile = File(rootDir, "shuhui_state_v1.json")
    private val stateBackupFile = File(rootDir, "shuhui_state_v1.json.bak")
    private val chapterTextLru = object : LruCache<String, String>(8) {}
    // 内存 AI 归档缓存（容量 6 本书），避免 Compose 重组查询章末梳理/节奏标签时在主线程反复解压 GZIP
    private val aiArchiveLru = object : LruCache<String, Map<String, AiSummaryRecord>>(6) {}

    private fun writeTextAtomically(target: File, content: String, keepBackup: File? = null) {
        synchronized(FILE_IO_LOCK) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${TMP_SEQ.incrementAndGet()}.${System.nanoTime()}.tmp")
            try {
                tmp.writeText(content, Charsets.UTF_8)
                if (keepBackup != null && target.exists() && target.length() > 2L) {
                    runCatching { target.copyTo(keepBackup, overwrite = true) }
                }
                if (!tmp.renameTo(target)) {
                    // Android / 某些文件系统在目标存在时 renameTo 可能返回 false，回退原子级安全覆盖
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }
    }

    fun contentFile(bookId: String): File = File(contentDir, "$bookId.dat")
    fun coverFile(bookId: String, suffix: String = "default"): File = File(coversDir, "${bookId}_$suffix.png")
    fun sourceFile(bookId: String, ext: String): File = File(sourceDir, "$bookId.$ext")
    fun tempFile(prefix: String): File = File(tempImportDir, "${prefix}_${System.currentTimeMillis()}.tmp")

    /**
     * 按书籍 ID + 字节偏移 + 字节长度随机读取章节 UTF-8 正文（带最近 8 章内存 LRU 缓存，切章零磁盘 I/O）
     */
    fun readChapterText(bookId: String, byteOffset: Long, byteLength: Int): String {
        if (byteLength <= 0) return ""
        val cacheKey = "$bookId|$byteOffset|$byteLength"
        chapterTextLru.get(cacheKey)?.let { return it }
        val file = contentFile(bookId)
        if (!file.exists()) return ""
        val text = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                if (byteOffset >= raf.length()) return@use ""
                val safeLen = byteLength.toLong().coerceAtMost(raf.length() - byteOffset).toInt()
                if (safeLen <= 0) return@use ""
                val buf = ByteArray(safeLen)
                raf.seek(byteOffset)
                raf.readFully(buf)
                String(buf, Charsets.UTF_8)
            }
        }.getOrDefault("")
        if (text.isNotEmpty() && text.length <= 250_000) {
            chapterTextLru.put(cacheKey, text)
        }
        return text
    }

    private fun evictBookChapterCache(bookId: String) {
        val prefix = "$bookId|"
        chapterTextLru.snapshot().keys.filter { it.startsWith(prefix) }.forEach { chapterTextLru.remove(it) }
    }

    /**
     * 将全书各章节正文连续写入 .dat 随机访问文件，返回带准确偏移量的 ChapterRef 列表与总字数
     */
    fun writeBookChapters(
        bookId: String,
        rawChapters: List<Triple<String, Int, String>>
    ): Pair<List<ChapterRef>, Long> {
        evictBookChapterCache(bookId)
        val outFile = contentFile(bookId)
        val refs = ArrayList<ChapterRef>(rawChapters.size)
        var offset = 0L
        var totalChars = 0L
        FileOutputStream(outFile).buffered().use { fos ->
            rawChapters.forEachIndexed { idx, (title, level, body) ->
                val cleanBody = body.trim()
                totalChars += cleanBody.length
                val bytes = cleanBody.toByteArray(Charsets.UTF_8)
                fos.write(bytes)
                refs.add(
                    ChapterRef(
                        index = idx,
                        title = title.ifBlank { "第 ${idx + 1} 节" },
                        level = level,
                        byteOffset = offset,
                        byteLength = bytes.size
                    )
                )
                offset += bytes.size
            }
        }
        return refs to totalChars
    }

    /**
     * 网文按需懒加载章节追加写入：直接追加到 .dat 文件末尾并返回新 (byteOffset, byteLength)，无需重写整本书
     */
    fun appendChapterText(bookId: String, body: String): Pair<Long, Int> = synchronized(FILE_IO_LOCK) {
        val outFile = contentFile(bookId)
        outFile.parentFile?.mkdirs()
        val cleanBody = body.trim()
        val bytes = cleanBody.toByteArray(Charsets.UTF_8)
        val offset = if (outFile.exists()) outFile.length() else 0L
        FileOutputStream(outFile, true).buffered().use { fos ->
            fos.write(bytes)
        }
        if (cleanBody.isNotEmpty() && cleanBody.length <= 250_000) {
            chapterTextLru.put("$bookId|$offset|${bytes.size}", cleanBody)
        }
        offset to bytes.size
    }

    /**
     * 删书时彻底清理所有关联文件：目录、AI 缓存、页面缓存、正文、封面、原文件、导入暂存与老 DOC 数据
     */
    fun deleteBookAssets(bookId: String) {
        evictBookChapterCache(bookId)
        aiArchiveLru.remove(bookId)
        runCatching { contentFile(bookId).delete() }
        runCatching { File(aiCacheDir, "$bookId.json.gz").delete() }
        runCatching { File(aiCacheDir, "${bookId}_bilingual.json").delete() }
        runCatching { File(aiCacheDir, "${bookId}_glossary.json").delete() }
        runCatching { bookParagraphAiFile(bookId).delete() }
        runCatching { bookRecapFile(bookId).delete() }
        runCatching { bookCharactersFile(bookId).delete() }
        runCatching { File(pageCacheDir, "$bookId.cache").delete() }
        coversDir.listFiles()?.filter { it.name.startsWith("${bookId}_") }?.forEach { it.delete() }
        sourceDir.listFiles()?.filter { it.name.startsWith("$bookId.") }?.forEach { it.delete() }
        tempImportDir.listFiles()?.filter { it.name.contains(bookId) }?.forEach { it.delete() }
        legacyDocDir.listFiles()?.filter { it.name.startsWith(bookId) }?.forEach { it.delete() }
    }

    // ==================== 本书双语译文缓存 & 术语表（清除译文缓存时保留术语表） ====================

    @Synchronized
    fun loadBookGlossary(bookId: String): List<GlossaryTerm> {
        val f = File(aiCacheDir, "${bookId}_glossary.json")
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val src = o.optString("source").trim()
                    val dst = o.optString("target").trim()
                    if (src.isNotEmpty() && dst.isNotEmpty()) {
                        add(GlossaryTerm(src, dst, o.optString("note")))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveBookGlossary(bookId: String, terms: List<GlossaryTerm>) {
        val f = File(aiCacheDir, "${bookId}_glossary.json")
        runCatching {
            val arr = JSONArray()
            terms.forEach { t ->
                arr.put(JSONObject().put("source", t.source).put("target", t.target).put("note", t.note))
            }
            writeTextAtomically(f, arr.toString())
        }
    }

    @Synchronized
    fun loadBookTranslations(bookId: String): MutableMap<String, String> {
        val f = File(aiCacheDir, "${bookId}_bilingual.json")
        if (!f.exists()) return mutableMapOf()
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val out = LinkedHashMap<String, String>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                out[k] = obj.optString(k)
            }
            out
        }.getOrDefault(mutableMapOf())
    }

    @Synchronized
    fun putBookTranslations(bookId: String, updates: Map<String, String>) {
        if (updates.isEmpty()) return
        val existing = loadBookTranslations(bookId)
        existing.putAll(updates)
        val f = File(aiCacheDir, "${bookId}_bilingual.json")
        runCatching {
            val obj = JSONObject()
            existing.forEach { (k, v) -> obj.put(k, v) }
            writeTextAtomically(f, obj.toString())
        }
    }

    @Synchronized
    fun clearBookTranslations(bookId: String) {
        runCatching { File(aiCacheDir, "${bookId}_bilingual.json").delete() }
    }

    // ==================== GZIP 压缩 AI 缓存（单书一份 .json.gz，章节 LRU 30） ====================

    @Synchronized
    fun loadBookAiArchive(bookId: String): MutableMap<String, AiSummaryRecord> {
        aiArchiveLru.get(bookId)?.let { return LinkedHashMap(it) }
        val gzFile = File(aiCacheDir, "$bookId.json.gz")
        if (!gzFile.exists()) {
            aiArchiveLru.put(bookId, emptyMap())
            return mutableMapOf()
        }
        val map = runCatching {
            val jsonText = GZIPInputStream(FileInputStream(gzFile)).use { gis ->
                gis.readBytes().toString(Charsets.UTF_8)
            }
            val root = JSONObject(jsonText)
            val recordsArr = root.optJSONArray("records") ?: JSONArray()
            val out = LinkedHashMap<String, AiSummaryRecord>()
            for (i in 0 until recordsArr.length()) {
                val obj = recordsArr.optJSONObject(i) ?: continue
                val rec = parseAiRecord(obj)
                out[rec.key] = rec
            }
            out
        }.getOrDefault(LinkedHashMap())
        aiArchiveLru.put(bookId, HashMap(map))
        return map
    }

    @Synchronized
    fun getAiRecord(bookId: String, key: String, touchUsedAt: Boolean = true): AiSummaryRecord? {
        val archive = loadBookAiArchive(bookId)
        val existing = archive[key] ?: return null
        if (touchUsedAt) {
            val updated = existing.copy(usedAt = System.currentTimeMillis())
            archive[key] = updated
            saveBookAiArchiveInternal(bookId, archive)
            return updated
        }
        return existing
    }

    @Synchronized
    fun putAiRecord(bookId: String, record: AiSummaryRecord) {
        val archive = loadBookAiArchive(bookId)
        val now = System.currentTimeMillis()
        archive[record.key] = record.copy(usedAt = now)

        // 单书章节缓存 LRU 上限 30，按最近使用时间 usedAt 淘汰（保留 "book" 全书导图槽位）
        val chapterEntries = archive.values
            .filter { it.key.startsWith("ch_") }
            .sortedByDescending { it.usedAt }
        if (chapterEntries.size > 30) {
            chapterEntries.drop(30).forEach { stale ->
                archive.remove(stale.key)
            }
        }
        saveBookAiArchiveInternal(bookId, archive)
    }

    private fun saveBookAiArchiveInternal(bookId: String, archive: Map<String, AiSummaryRecord>) {
        aiArchiveLru.put(bookId, HashMap(archive))
        val gzFile = File(aiCacheDir, "$bookId.json.gz")
        val tmpFile = File(aiCacheDir, "$bookId.${System.nanoTime()}.json.gz.tmp")
        runCatching {
            val arr = JSONArray()
            archive.values.forEach { arr.put(serializeAiRecord(it)) }
            val root = JSONObject().put("bookId", bookId).put("records", arr)
            val rawBytes = root.toString().toByteArray(Charsets.UTF_8)
            GZIPOutputStream(FileOutputStream(tmpFile)).use { gos ->
                gos.write(rawBytes)
            }
            if (!tmpFile.renameTo(gzFile)) {
                tmpFile.copyTo(gzFile, overwrite = true)
                tmpFile.delete()
            }
        }
        if (tmpFile.exists()) runCatching { tmpFile.delete() }
    }

    fun getAiCacheStats(): Pair<Int, Long> {
        val files = aiCacheDir.listFiles()?.filter {
            it.isFile && (it.name.endsWith(".json.gz") || it.name.endsWith("_recap.json") || it.name.endsWith("_para_ai.json") || it.name.endsWith("_chars.json"))
        }.orEmpty()
        val totalBytes = files.sumOf { it.length() }
        val bookCount = files.count { it.name.endsWith(".json.gz") }
            .coerceAtLeast(if (files.isNotEmpty()) 1 else 0)
        return bookCount to totalBytes
    }

    fun getBilingualAndTempCacheBytes(): Long {
        val biBytes = aiCacheDir.listFiles()?.filter { it.isFile && it.name.endsWith("_bilingual.json") }?.sumOf { it.length() } ?: 0L
        val pageBytes = pageCacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val tmpBytes = tempImportDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return biBytes + pageBytes + tmpBytes
    }

    @Synchronized
    fun clearBilingualAndTempCache() {
        aiCacheDir.listFiles()?.filter { it.isFile && it.name.endsWith("_bilingual.json") }?.forEach { it.delete() }
        pageCacheDir.listFiles()?.forEach { it.deleteRecursively() }
        tempImportDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun bookParagraphAiFile(bookId: String): File =
        File(aiCacheDir, "${bookId.replace(Regex("[^a-zA-Z0-9._-]"), "_")}_para_ai.json")

    private fun paragraphCacheKey(chapterTitle: String, selectedText: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-1")
        val raw = "${chapterTitle.trim()}|${selectedText.trim().take(240)}"
        return md.digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(20)
    }

    @Synchronized
    fun loadParagraphAiHistory(bookId: String, chapterTitle: String, selectedText: String): List<ChatTurn>? {
        val file = bookParagraphAiFile(bookId)
        if (!file.exists()) return null
        val key = paragraphCacheKey(chapterTitle, selectedText)
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val entry = root.optJSONObject(key) ?: return null
            val turnsArr = entry.optJSONArray("turns") ?: return null
            val list = buildList {
                for (i in 0 until turnsArr.length()) {
                    val o = turnsArr.optJSONObject(i) ?: continue
                    val role = o.optString("role")
                    val content = o.optString("content")
                    if (role.isNotBlank() && content.isNotBlank()) add(ChatTurn(role, content))
                }
            }
            if (list.isEmpty()) null else list
        }.getOrNull()
    }

    @Synchronized
    fun saveParagraphAiHistory(bookId: String, chapterTitle: String, selectedText: String, turns: List<ChatTurn>) {
        if (turns.isEmpty()) return
        val file = bookParagraphAiFile(bookId)
        val key = paragraphCacheKey(chapterTitle, selectedText)
        runCatching {
            val root = if (file.exists()) runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() } else JSONObject()
            val arr = JSONArray()
            turns.takeLast(12).forEach { t ->
                arr.put(JSONObject().put("role", t.role).put("content", t.content))
            }
            root.put(key, JSONObject().put("turns", arr).put("at", System.currentTimeMillis()))
            // 保留最近 40 条段落精读记录
            val keys = root.keys().asSequence().toList()
            if (keys.size > 40) {
                keys.sortedBy { root.optJSONObject(it)?.optLong("at", 0L) ?: 0L }
                    .take(keys.size - 40)
                    .forEach { root.remove(it) }
            }
            writeTextAtomically(file, root.toString())
        }
    }

    private fun bookRecapFile(bookId: String): File = File(aiCacheDir, "${bookId.replace(Regex("[^a-zA-Z0-9._-]"), "_")}_recap.json")

    @Synchronized
    fun saveBookRecapCache(bookId: String, chapterIndex: Int, text: String) {
        if (text.isBlank()) return
        runCatching {
            val obj = JSONObject()
                .put("chapterIndex", chapterIndex)
                .put("text", text)
                .put("savedAt", System.currentTimeMillis())
            writeTextAtomically(bookRecapFile(bookId), obj.toString())
        }
    }

    @Synchronized
    fun loadBookRecapCache(bookId: String, chapterIndex: Int): String? {
        val file = bookRecapFile(bookId)
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            if (obj.optInt("chapterIndex", -1) == chapterIndex) {
                obj.optString("text").trim().ifBlank { null }
            } else null
        }.getOrNull()
    }

    private fun bookCharactersFile(bookId: String): File = File(aiCacheDir, "${bookId.replace(Regex("[^a-zA-Z0-9._-]"), "_")}_chars.json")

    @Synchronized
    fun saveBookCharactersCache(bookId: String, chapterIndex: Int, items: List<CharacterCardItem>) {
        if (items.isEmpty()) return
        runCatching {
            val arr = JSONArray()
            items.forEach {
                arr.put(
                    JSONObject()
                        .put("name", it.name)
                        .put("role", it.role)
                        .put("relation", it.relation)
                        .put("firstSeen", it.firstSeen)
                        .put("note", it.note)
                )
            }
            val obj = JSONObject()
                .put("chapterIndex", chapterIndex)
                .put("items", arr)
                .put("savedAt", System.currentTimeMillis())
            writeTextAtomically(bookCharactersFile(bookId), obj.toString())
        }
    }

    @Synchronized
    fun loadBookCharactersCache(bookId: String, chapterIndex: Int): List<CharacterCardItem>? {
        val file = bookCharactersFile(bookId)
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            if (obj.optInt("chapterIndex", -1) != chapterIndex) return null
            val arr = obj.optJSONArray("items") ?: return null
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val n = o.optString("name").trim()
                    if (n.isNotEmpty()) {
                        add(
                            CharacterCardItem(
                                name = n,
                                role = o.optString("role").trim(),
                                relation = o.optString("relation").trim(),
                                firstSeen = o.optString("firstSeen").trim(),
                                note = o.optString("note").trim()
                            )
                        )
                    }
                }
            }.ifEmpty { null }
        }.getOrNull()
    }

    @Synchronized
    fun clearAllAiCache() {
        aiArchiveLru.evictAll()
        // 仅清理 AI 生成缓存（与 getAiCacheStats 口径一致），保留用户的本书术语表 (_glossary.json) 与双语缓存 (_bilingual.json)
        aiCacheDir.listFiles()?.filter {
            it.isFile && (it.name.endsWith(".json.gz") || it.name.endsWith("_recap.json") || it.name.endsWith("_para_ai.json") || it.name.endsWith("_chars.json"))
        }?.forEach { it.delete() }
    }

    // ==================== 小荟荐书跨会话记忆（对话历史 + 避雷书名 + 画像排除） ====================

    private val aiRecoMemoryFile = File(rootDir, "ai_reco_memory.json")

    @Synchronized
    fun loadAiRecoMemory(): AiRecoMemory {
        if (!aiRecoMemoryFile.exists()) return AiRecoMemory()
        return runCatching {
            val root = JSONObject(aiRecoMemoryFile.readText(Charsets.UTF_8))
            val hist = buildList {
                val arr = root.optJSONArray("history") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val role = o.optString("role")
                    val content = o.optString("content")
                    if (role.isNotBlank() && content.isNotBlank()) add(ChatTurn(role, content))
                }
            }.takeLast(12)
            val dismissed = buildList {
                val arr = root.optJSONArray("dismissedTitles") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                }
            }.distinct().takeLast(60)
            val excluded = buildList {
                val arr = root.optJSONArray("excludedProfileBookIds") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                }
            }.distinct()
            AiRecoMemory(hist, dismissed, excluded)
        }.getOrDefault(AiRecoMemory())
    }

    @Synchronized
    fun saveAiRecoMemory(memory: AiRecoMemory) {
        runCatching {
            val histArr = JSONArray()
            memory.history.takeLast(12).forEach {
                histArr.put(JSONObject().put("role", it.role).put("content", it.content))
            }
            val dismissedArr = JSONArray()
            memory.dismissedTitles.distinct().takeLast(60).forEach { dismissedArr.put(it) }
            val excludedArr = JSONArray()
            memory.excludedProfileBookIds.distinct().forEach { excludedArr.put(it) }
            val root = JSONObject()
                .put("history", histArr)
                .put("dismissedTitles", dismissedArr)
                .put("excludedProfileBookIds", excludedArr)
            writeTextAtomically(aiRecoMemoryFile, root.toString())
        }
    }

    // ==================== 网文书源持久化（web_novel_sources.json） ====================

    private val webNovelSourcesFile = File(rootDir, "web_novel_sources.json")

    @Synchronized
    fun loadWebNovelSources(): List<com.shuhui.reader.core.webnovel.WebNovelSource> {
        if (!webNovelSourcesFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(webNovelSourcesFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val raw = o.optString("rawJson")
                    val parsed = if (raw.isNotBlank()) {
                        com.shuhui.reader.core.webnovel.WebNovelSourceEngine.parseSourcesFromJson(raw).firstOrNull()
                    } else null
                    if (parsed != null) {
                        add(
                            parsed.copy(
                                enabled = o.optBoolean("enabled", parsed.enabled),
                                lastLatencyMs = if (o.has("lastLatencyMs")) o.optLong("lastLatencyMs") else null,
                                lastStatusOk = if (o.has("lastStatusOk")) o.optBoolean("lastStatusOk") else null
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveWebNovelSources(sources: List<com.shuhui.reader.core.webnovel.WebNovelSource>) {
        runCatching {
            val arr = JSONArray()
            sources.forEach { s ->
                val obj = JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("enabled", s.enabled)
                    .put("rawJson", s.rawJson)
                s.lastLatencyMs?.let { obj.put("lastLatencyMs", it) }
                s.lastStatusOk?.let { obj.put("lastStatusOk", it) }
                arr.put(obj)
            }
            writeTextAtomically(webNovelSourcesFile, arr.toString())
        }
    }

    // ==================== 全局持久化状态 ====================

    data class PersistedAppState(
        val seededDefaults: Boolean = false,
        val books: List<BookItem> = emptyList(),
        val marks: List<BookmarkEntry> = emptyList(),
        val days: Map<String, DailyStudyStat> = emptyMap(),
        val awards: Map<String, AwardBadge> = emptyMap(),
        val rankAi: Map<String, RankZeroSpoilerGuide> = emptyMap(),
        val ai: AiConfig = AiConfig(),
        val prefs: ReaderPrefs = ReaderPrefs(),
        val sort: ShelfSort = ShelfSort.RECENT,
        val isListView: Boolean = false,
        val isShelfExpanded: Boolean = false,
        val searchHistory: List<String> = emptyList(),
        val quarkCookie: String = ""
    )

    fun loadAppState(): PersistedAppState = synchronized(STATE_LOCK) {
        val candidates = listOf(stateFile, stateBackupFile).filter { it.exists() && it.length() > 2L }
        if (candidates.isEmpty()) return PersistedAppState()
        for (candidate in candidates) {
            val parsed = runCatching { parseAppStateJson(JSONObject(candidate.readText(Charsets.UTF_8))) }.getOrNull()
            if (parsed != null) return parsed
        }
        return PersistedAppState()
    }

    private fun parseAppStateJson(root: JSONObject): PersistedAppState {
            val books = mutableListOf<BookItem>()
            val booksArr = root.optJSONArray("books") ?: JSONArray()
            for (i in 0 until booksArr.length()) {
                booksArr.optJSONObject(i)?.let { books.add(parseBook(it)) }
            }

            val marks = mutableListOf<BookmarkEntry>()
            val marksArr = root.optJSONArray("marks") ?: JSONArray()
            for (i in 0 until marksArr.length()) {
                marksArr.optJSONObject(i)?.let { obj ->
                    marks.add(
                        BookmarkEntry(
                            id = obj.optString("id"),
                            bookId = obj.optString("bookId"),
                            chapterIndex = obj.optInt("chapterIndex"),
                            chapterTitle = obj.optString("chapterTitle"),
                            pageIndex = obj.optInt("pageIndex"),
                            quoteText = obj.optString("quoteText"),
                            isExcerpt = obj.optBoolean("isExcerpt", true),
                            createdAt = obj.optLong("createdAt"),
                            isAiNote = obj.optBoolean("isAiNote", false),
                            noteTitle = obj.optString("noteTitle", "")
                        )
                    )
                }
            }

            val days = LinkedHashMap<String, DailyStudyStat>()
            root.optJSONObject("days")?.let { dObj ->
                dObj.keys().forEach { dateKey ->
                    val item = dObj.optJSONObject(dateKey)
                    if (item != null) {
                        days[dateKey] = DailyStudyStat(
                            date = dateKey,
                            minutes = item.optInt("minutes", 0),
                            pages = item.optInt("pages", 0)
                        )
                    }
                }
            }

            val awards = LinkedHashMap<String, AwardBadge>()
            root.optJSONObject("awards")?.let { aObj ->
                aObj.keys().forEach { k ->
                    val item = aObj.optJSONObject(k)
                    if (item != null) {
                        awards[k] = AwardBadge(
                            id = k,
                            title = item.optString("title"),
                            subtitle = item.optString("subtitle"),
                            unlockedAt = item.optLong("unlockedAt")
                        )
                    }
                }
            }

            val rankAi = LinkedHashMap<String, RankZeroSpoilerGuide>()
            root.optJSONObject("rankAi")?.let { rObj ->
                rObj.keys().forEach { k ->
                    val item = rObj.optJSONObject(k)
                    if (item != null) {
                        rankAi[k] = RankZeroSpoilerGuide(
                            cacheKey = k,
                            aboutTitle = item.optString("aboutTitle"),
                            about = item.optString("about"),
                            vibeTitle = item.optString("vibeTitle"),
                            vibe = item.optString("vibe"),
                            usedAt = item.optLong("usedAt")
                        )
                    }
                }
            }

            val aiObj = root.optJSONObject("ai") ?: JSONObject()
            val savedPresetId = aiObj.optString("presetId", "builtin")
            val savedBaseUrl = aiObj.optString("baseUrl", "")
            val inferredMode = when {
                aiObj.has("channelMode") -> aiObj.optString("channelMode", "builtin")
                savedPresetId == "builtin" && savedBaseUrl.isBlank() -> "builtin"
                else -> "single"
            }
            val ai = AiConfig(
                channelMode = inferredMode,
                dualStrategy = aiObj.optString("dualStrategy", "failover"),
                presetId = savedPresetId,
                baseUrl = savedBaseUrl,
                apiKey = aiObj.optString("apiKey", ""),
                model = aiObj.optString("model", ""),
                customHeadersJson = aiObj.optString("customHeadersJson", ""),
                backupEnabled = aiObj.optBoolean("backupEnabled", true),
                backupPresetId = aiObj.optString("backupPresetId", "zhipu"),
                backupBaseUrl = aiObj.optString("backupBaseUrl", ""),
                backupApiKey = aiObj.optString("backupApiKey", ""),
                backupModel = aiObj.optString("backupModel", ""),
                backupCustomHeadersJson = aiObj.optString("backupCustomHeadersJson", ""),
                defaultView = aiObj.optString("defaultView", "cards"),
                autoPrompt = aiObj.optBoolean("autoPrompt", true),
                autoRecapOnReopen = aiObj.optBoolean("autoRecapOnReopen", true),
                showAiEntryInReader = aiObj.optBoolean("showAiEntryInReader", true),
                prefetchEnabled = aiObj.optBoolean("prefetchEnabled", true),
                prefetchWifiOnly = aiObj.optBoolean("prefetchWifiOnly", true),
                prefetchChapterSummary = aiObj.optBoolean("prefetchChapterSummary", true),
                prefetchNextChapter = aiObj.optBoolean("prefetchNextChapter", true),
                prefetchBookMindMap = aiObj.optBoolean("prefetchBookMindMap", true),
                prefetchRecapOnExit = aiObj.optBoolean("prefetchRecapOnExit", true),
                prefetchRankGuides = aiObj.optBoolean("prefetchRankGuides", true),
                chapterDwellSeconds = aiObj.optInt("chapterDwellSeconds", 5),
                bookQueueIntervalMs = aiObj.optLong("bookQueueIntervalMs", 1200L)
            )

            val pObj = root.optJSONObject("prefs") ?: JSONObject()
            val prefs = ReaderPrefs(
                isNightMode = pObj.optBoolean("isNightMode", false),
                followSystemDark = pObj.optBoolean("followSystemDark", false),
                dayThemeId = pObj.optString("dayThemeId", "day_porcelain"),
                nightThemeId = pObj.optString("nightThemeId", "night_twilight"),
                themeId = pObj.optString("themeId", "warm_ivory"),
                eyeCareDimPercent = pObj.optInt("eyeCareDimPercent", 0).coerceIn(0, 55),
                wallpaperId = pObj.optString("wallpaperId", "none"),
                customWallpaperPath = pObj.optString("customWallpaperPath", "").takeIf { it.isNotBlank() },
                wallpaperAlpha = pObj.optDouble("wallpaperAlpha", 0.28).toFloat().coerceIn(0f, 1f),
                fontFamilyId = pObj.optString("fontFamilyId", "serif"),
                fontSizeSp = pObj.optDouble("fontSizeSp", 18.5).toFloat().coerceIn(13f, 34f),
                fontWeightVal = pObj.optInt("fontWeightVal", 400).coerceIn(300, 700),
                lineSpacingMult = pObj.optDouble("lineSpacingMult", 1.76).toFloat().coerceIn(1.2f, 2.5f),
                letterSpacingSp = pObj.optDouble("letterSpacingSp", 0.55).toFloat().coerceIn(0f, 2.5f),
                paragraphSpacingDp = pObj.optDouble("paragraphSpacingDp", 14.0).toFloat().coerceIn(2f, 32f),
                pageMarginDp = pObj.optDouble("pageMarginDp", 26.0).toFloat().coerceIn(12f, 48f),
                firstLineIndent = pObj.optBoolean("firstLineIndent", true),
                textAlignJustify = pObj.optBoolean("textAlignJustify", true),
                cjkPunctuationOptimize = pObj.optBoolean("cjkPunctuationOptimize", true),
                twoColumnOnWide = pObj.optBoolean("twoColumnOnWide", true),
                pageMode = runCatching { PageTurnMode.valueOf(pObj.optString("pageMode", "CURL_3D")) }.getOrDefault(PageTurnMode.CURL_3D),
                volumeKeyPaging = pObj.optBoolean("volumeKeyPaging", true),
                keepScreenOn = pObj.optBoolean("keepScreenOn", true),
                autoScrollSpeed = pObj.optDouble("autoScrollSpeed", 0.0).toFloat(),
                eyeRulerEnabled = pObj.optBoolean("eyeRulerEnabled", false),
                eyeRulerYFraction = pObj.optDouble("eyeRulerYFraction", 0.42).toFloat().coerceIn(0.15f, 0.85f),
                hapticStrength = runCatching { HapticStrength.valueOf(pObj.optString("hapticStrength", "MEDIUM")) }.getOrDefault(HapticStrength.MEDIUM),
                dailyGoalMinutes = pObj.optInt("dailyGoalMinutes", 30).coerceIn(5, 300),
                offlineTranslateEnabled = pObj.optBoolean("offlineTranslateEnabled", false),
                offlineTtsEnabled = pObj.optBoolean("offlineTtsEnabled", false),
                offlineTtsSpeakerId = pObj.optInt("offlineTtsSpeakerId", 47).coerceIn(45, 52),
                ttsEngineMode = runCatching {
                    val savedMode = pObj.optString("ttsEngineMode", "")
                    if (savedMode.isNotBlank()) TtsEngineMode.valueOf(savedMode)
                    else if (pObj.optBoolean("offlineTtsEnabled", false)) TtsEngineMode.OFFLINE_KOKORO
                    else TtsEngineMode.EDGE_ONLINE
                }.getOrDefault(TtsEngineMode.EDGE_ONLINE),
                edgeTtsVoiceId = pObj.optString("edgeTtsVoiceId", "zh-CN-XiaoxiaoNeural").ifBlank { "zh-CN-XiaoxiaoNeural" },
                bilingualMode = pObj.optInt("bilingualMode", 0).coerceIn(0, 2),
                autoBackupEnabled = pObj.optBoolean("autoBackupEnabled", false),
                autoBackupHour = pObj.optInt("autoBackupHour", 22).coerceIn(0, 23),
                autoBackupMinute = pObj.optInt("autoBackupMinute", 0).coerceIn(0, 59),
                lastAutoBackupDate = pObj.optString("lastAutoBackupDate", "")
            )

            val history = mutableListOf<String>()
            val histArr = root.optJSONArray("searchHistory") ?: JSONArray()
            for (i in 0 until histArr.length()) {
                histArr.optString(i)?.takeIf { it.isNotBlank() }?.let { history.add(it) }
            }

            return PersistedAppState(
                seededDefaults = root.optBoolean("seededDefaults", false),
                books = books,
                marks = marks,
                days = days,
                awards = awards,
                rankAi = rankAi,
                ai = ai,
                prefs = prefs,
                sort = runCatching { ShelfSort.valueOf(root.optString("sort", "RECENT")) }.getOrDefault(ShelfSort.RECENT),
                isListView = root.optBoolean("list", false),
                isShelfExpanded = root.optBoolean("isShelfExpanded", false),
                searchHistory = history,
                quarkCookie = root.optString("quarkCookie", "")
            )
    }

    fun saveAppState(state: PersistedAppState) = synchronized(STATE_LOCK) {
        runCatching {
            val root = JSONObject()
            root.put("seededDefaults", state.seededDefaults)
            root.put("sort", state.sort.name)
            root.put("list", state.isListView)
            root.put("isShelfExpanded", state.isShelfExpanded)
            root.put("quarkCookie", state.quarkCookie)

            val booksArr = JSONArray()
            state.books.forEach { booksArr.put(serializeBook(it)) }
            root.put("books", booksArr)

            val marksArr = JSONArray()
            state.marks.forEach { m ->
                marksArr.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("bookId", m.bookId)
                        .put("chapterIndex", m.chapterIndex)
                        .put("chapterTitle", m.chapterTitle)
                        .put("pageIndex", m.pageIndex)
                        .put("quoteText", m.quoteText)
                        .put("isExcerpt", m.isExcerpt)
                        .put("createdAt", m.createdAt)
                        .put("isAiNote", m.isAiNote)
                        .put("noteTitle", m.noteTitle)
                )
            }
            root.put("marks", marksArr)

            val daysObj = JSONObject()
            state.days.forEach { (k, v) ->
                daysObj.put(k, JSONObject().put("minutes", v.minutes).put("pages", v.pages))
            }
            root.put("days", daysObj)

            val awardsObj = JSONObject()
            state.awards.forEach { (k, v) ->
                awardsObj.put(
                    k,
                    JSONObject()
                        .put("title", v.title)
                        .put("subtitle", v.subtitle)
                        .put("unlockedAt", v.unlockedAt)
                )
            }
            root.put("awards", awardsObj)

            // rankAi 本地缓存 LRU 40 条
            val rankObj = JSONObject()
            state.rankAi.values
                .sortedByDescending { it.usedAt }
                .take(40)
                .forEach { g ->
                    rankObj.put(
                        g.cacheKey,
                        JSONObject()
                            .put("aboutTitle", g.aboutTitle)
                            .put("about", g.about)
                            .put("vibeTitle", g.vibeTitle)
                            .put("vibe", g.vibe)
                            .put("usedAt", g.usedAt)
                    )
                }
            root.put("rankAi", rankObj)

            root.put(
                "ai",
                JSONObject()
                    .put("channelMode", state.ai.channelMode)
                    .put("dualStrategy", state.ai.dualStrategy)
                    .put("presetId", state.ai.presetId)
                    .put("baseUrl", state.ai.baseUrl)
                    .put("apiKey", state.ai.apiKey)
                    .put("model", state.ai.model)
                    .put("customHeadersJson", state.ai.customHeadersJson)
                    .put("backupEnabled", state.ai.backupEnabled)
                    .put("backupPresetId", state.ai.backupPresetId)
                    .put("backupBaseUrl", state.ai.backupBaseUrl)
                    .put("backupApiKey", state.ai.backupApiKey)
                    .put("backupModel", state.ai.backupModel)
                    .put("backupCustomHeadersJson", state.ai.backupCustomHeadersJson)
                    .put("defaultView", state.ai.defaultView)
                    .put("autoPrompt", state.ai.autoPrompt)
                    .put("autoRecapOnReopen", state.ai.autoRecapOnReopen)
                    .put("showAiEntryInReader", state.ai.showAiEntryInReader)
                    .put("prefetchEnabled", state.ai.prefetchEnabled)
                    .put("prefetchWifiOnly", state.ai.prefetchWifiOnly)
                    .put("prefetchChapterSummary", state.ai.prefetchChapterSummary)
                    .put("prefetchNextChapter", state.ai.prefetchNextChapter)
                    .put("prefetchBookMindMap", state.ai.prefetchBookMindMap)
                    .put("prefetchRecapOnExit", state.ai.prefetchRecapOnExit)
                    .put("prefetchRankGuides", state.ai.prefetchRankGuides)
                    .put("chapterDwellSeconds", state.ai.chapterDwellSeconds)
                    .put("bookQueueIntervalMs", state.ai.bookQueueIntervalMs)
            )

            val p = state.prefs
            root.put(
                "prefs",
                JSONObject()
                    .put("isNightMode", p.isNightMode)
                    .put("followSystemDark", p.followSystemDark)
                    .put("dayThemeId", p.dayThemeId)
                    .put("nightThemeId", p.nightThemeId)
                    .put("themeId", p.themeId)
                    .put("eyeCareDimPercent", p.eyeCareDimPercent)
                    .put("wallpaperId", p.wallpaperId)
                    .put("customWallpaperPath", p.customWallpaperPath ?: "")
                    .put("wallpaperAlpha", p.wallpaperAlpha.toDouble())
                    .put("fontFamilyId", p.fontFamilyId)
                    .put("fontSizeSp", p.fontSizeSp.toDouble())
                    .put("fontWeightVal", p.fontWeightVal)
                    .put("lineSpacingMult", p.lineSpacingMult.toDouble())
                    .put("letterSpacingSp", p.letterSpacingSp.toDouble())
                    .put("paragraphSpacingDp", p.paragraphSpacingDp.toDouble())
                    .put("pageMarginDp", p.pageMarginDp.toDouble())
                    .put("firstLineIndent", p.firstLineIndent)
                    .put("textAlignJustify", p.textAlignJustify)
                    .put("cjkPunctuationOptimize", p.cjkPunctuationOptimize)
                    .put("twoColumnOnWide", p.twoColumnOnWide)
                    .put("pageMode", p.pageMode.name)
                    .put("volumeKeyPaging", p.volumeKeyPaging)
                    .put("keepScreenOn", p.keepScreenOn)
                    .put("autoScrollSpeed", p.autoScrollSpeed.toDouble())
                    .put("eyeRulerEnabled", p.eyeRulerEnabled)
                    .put("eyeRulerYFraction", p.eyeRulerYFraction.toDouble())
                    .put("hapticStrength", p.hapticStrength.name)
                    .put("dailyGoalMinutes", p.dailyGoalMinutes)
                    .put("offlineTranslateEnabled", p.offlineTranslateEnabled)
                    .put("offlineTtsEnabled", p.offlineTtsEnabled)
                    .put("offlineTtsSpeakerId", p.offlineTtsSpeakerId)
                    .put("ttsEngineMode", p.ttsEngineMode.name)
                    .put("edgeTtsVoiceId", p.edgeTtsVoiceId)
                    .put("bilingualMode", p.bilingualMode)
                    .put("autoBackupEnabled", p.autoBackupEnabled)
                    .put("autoBackupHour", p.autoBackupHour)
                    .put("autoBackupMinute", p.autoBackupMinute)
                    .put("lastAutoBackupDate", p.lastAutoBackupDate)
            )

            val histArr = JSONArray()
            state.searchHistory.take(20).forEach { histArr.put(it) }
            root.put("searchHistory", histArr)

            writeTextAtomically(stateFile, root.toString(), keepBackup = stateBackupFile)
        }
    }

    private fun serializeBook(b: BookItem): JSONObject {
        val chArr = JSONArray()
        b.chapters.forEach { c ->
            val chObj = JSONObject()
                .put("i", c.index)
                .put("t", c.title)
                .put("lv", c.level)
                .put("o", c.byteOffset)
                .put("l", c.byteLength)
            if (!c.remoteUrl.isNullOrBlank()) {
                chObj.put("u", c.remoteUrl)
            }
            chArr.put(chObj)
        }
        return JSONObject()
            .put("id", b.id)
            .put("sha256", b.sha256)
            .put("title", b.title)
            .put("author", b.author)
            .put("format", b.format.name)
            .put("addedAt", b.addedAt)
            .put("lastReadAt", b.lastReadAt)
            .put("currentChapter", b.currentChapter)
            .put("currentPageInChapter", b.currentPageInChapter)
            .put("scrollCharOffset", b.scrollCharOffset)
            .put("progress", b.progress.toDouble())
            .put("totalChars", b.totalChars)
            .put("totalReadMinutes", b.totalReadMinutes)
            .put("paletteIndex", b.paletteIndex)
            .put("customCoverColorArgb", b.customCoverColorArgb ?: JSONObject.NULL)
            .put("coverImagePath", b.coverImagePath ?: "")
            .put("defaultCoverImagePath", b.defaultCoverImagePath ?: "")
            .put("sourceFilePath", b.sourceFilePath ?: "")
            .put("isFixedLayout", b.isFixedLayout)
            .put("webNovelSourceId", b.webNovelSourceId ?: "")
            .put("webNovelBookUrl", b.webNovelBookUrl ?: "")
            .put("webNovelLatestChapter", b.webNovelLatestChapter)
            .put("chapters", chArr)
    }

    private fun parseBook(obj: JSONObject): BookItem {
        val chArr = obj.optJSONArray("chapters") ?: JSONArray()
        val chapters = ArrayList<ChapterRef>(chArr.length())
        for (i in 0 until chArr.length()) {
            val c = chArr.optJSONObject(i) ?: continue
            chapters.add(
                ChapterRef(
                    index = c.optInt("i", i),
                    title = c.optString("t", "第 ${i + 1} 章"),
                    level = c.optInt("lv", 0),
                    byteOffset = c.optLong("o", 0L),
                    byteLength = c.optInt("l", 0),
                    remoteUrl = c.optString("u").takeIf { it.isNotBlank() }
                )
            )
        }
        return BookItem(
            id = obj.optString("id"),
            sha256 = obj.optString("sha256"),
            title = obj.optString("title"),
            author = obj.optString("author", "佚名"),
            format = runCatching { BookFormat.valueOf(obj.optString("format", "TXT")) }.getOrDefault(BookFormat.TXT),
            addedAt = obj.optLong("addedAt"),
            lastReadAt = obj.optLong("lastReadAt"),
            currentChapter = obj.optInt("currentChapter", 0),
            currentPageInChapter = obj.optInt("currentPageInChapter", 0),
            scrollCharOffset = obj.optInt("scrollCharOffset", 0),
            progress = obj.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
            totalChars = obj.optLong("totalChars", 0L),
            totalReadMinutes = obj.optInt("totalReadMinutes", 0),
            paletteIndex = obj.optInt("paletteIndex", 0),
            customCoverColorArgb = if (obj.isNull("customCoverColorArgb")) null else obj.optInt("customCoverColorArgb"),
            coverImagePath = obj.optString("coverImagePath").takeIf { it.isNotBlank() },
            defaultCoverImagePath = obj.optString("defaultCoverImagePath").takeIf { it.isNotBlank() },
            sourceFilePath = obj.optString("sourceFilePath").takeIf { it.isNotBlank() },
            isFixedLayout = obj.optBoolean("isFixedLayout", false),
            chapters = chapters,
            webNovelSourceId = obj.optString("webNovelSourceId").takeIf { it.isNotBlank() },
            webNovelBookUrl = obj.optString("webNovelBookUrl").takeIf { it.isNotBlank() },
            webNovelLatestChapter = obj.optString("webNovelLatestChapter", "")
        )
    }

    private fun serializeAiRecord(r: AiSummaryRecord): JSONObject {
        val cardsArr = JSONArray()
        r.cards.forEach { c ->
            cardsArr.put(
                JSONObject()
                    .put("tag", c.tag)
                    .put("title", c.title)
                    .put("body", c.body)
                    .put("quote", c.quote)
            )
        }
        val flowArr = JSONArray()
        r.flow.forEach { f ->
            flowArr.put(
                JSONObject()
                    .put("kind", f.kind)
                    .put("title", f.title)
                    .put("detail", f.detail)
            )
        }
        val qArr = JSONArray()
        r.questions.forEach { qArr.put(it) }
        val obj = JSONObject()
            .put("key", r.key)
            .put("title", r.title)
            .put("headline", r.headline)
            .put("summary", r.summary)
            .put("cards", cardsArr)
            .put("flow", flowArr)
            .put("questions", qArr)
            .put("at", r.at)
            .put("usedAt", r.usedAt)
            .put("model", r.model)
            .put("paceTag", r.paceTag)
            .put("podcastScript", r.podcastScript)
        if (r.mindmap != null) {
            obj.put("mindmap", serializeMindMap(r.mindmap))
        }
        return obj
    }

    private fun serializeMindMap(node: AiMindMapNode): JSONObject {
        val arr = JSONArray()
        node.children.forEach { arr.put(serializeMindMap(it)) }
        return JSONObject()
            .put("title", node.title)
            .put("note", node.note)
            .put("children", arr)
    }

    private fun parseAiRecord(obj: JSONObject): AiSummaryRecord {
        val cards = mutableListOf<AiKnowledgeCard>()
        val cardsArr = obj.optJSONArray("cards") ?: JSONArray()
        for (i in 0 until cardsArr.length()) {
            val c = cardsArr.optJSONObject(i) ?: continue
            cards.add(
                AiKnowledgeCard(
                    tag = c.optString("tag", "核心观点"),
                    title = c.optString("title"),
                    body = c.optString("body"),
                    quote = c.optString("quote")
                )
            )
        }
        val flow = mutableListOf<AiFlowStep>()
        val flowArr = obj.optJSONArray("flow") ?: JSONArray()
        for (i in 0 until flowArr.length()) {
            val f = flowArr.optJSONObject(i) ?: continue
            flow.add(
                AiFlowStep(
                    kind = f.optString("kind", "发展"),
                    title = f.optString("title"),
                    detail = f.optString("detail")
                )
            )
        }
        val questions = mutableListOf<String>()
        val qArr = obj.optJSONArray("questions") ?: JSONArray()
        for (i in 0 until qArr.length()) {
            qArr.optString(i)?.takeIf { it.isNotBlank() }?.let { questions.add(it) }
        }
        val mm = obj.optJSONObject("mindmap")?.let { parseMindMap(it, 1) }
        return AiSummaryRecord(
            key = obj.optString("key"),
            title = obj.optString("title"),
            headline = obj.optString("headline"),
            summary = obj.optString("summary"),
            cards = cards,
            flow = flow,
            questions = questions,
            mindmap = mm,
            at = obj.optLong("at"),
            usedAt = obj.optLong("usedAt"),
            model = obj.optString("model"),
            paceTag = obj.optString("paceTag", ""),
            podcastScript = obj.optString("podcastScript", "")
        )
    }

    private fun parseMindMap(obj: JSONObject, depth: Int): AiMindMapNode {
        val children = mutableListOf<AiMindMapNode>()
        if (depth < 3) {
            val arr = obj.optJSONArray("children") ?: JSONArray()
            for (i in 0 until minOf(arr.length(), 6)) {
                arr.optJSONObject(i)?.let { children.add(parseMindMap(it, depth + 1)) }
            }
        }
        return AiMindMapNode(
            title = obj.optString("title"),
            note = obj.optString("note"),
            children = children
        )
    }

    /**
     * 首次安装置入三部精选公版文学名篇，让用户开箱即可体验竖排短书名封面、3D 仿真翻页、AI 梳理与听书
     */
    fun seedStarterBooksIfEmpty(): List<BookItem> {
        val now = System.currentTimeMillis()
        val starters = listOf(
            StarterSpec(
                id = "starter_renjiancihua",
                title = "人间词话",
                author = "王国维",
                palette = 0,
                chapters = listOf(
                    "卷一 · 境界之说" to """
                        词以境界为最上。有境界则自成高格，自有名句。五代、北宋之词所以独绝者在此。

                        有造境，有写境，此理想与写实二派之所由分。然二者颇难分别。因大诗人所造之境，必合乎自然，所写之境，亦必邻于理想故也。

                        有有我之境，有无我之境。“泪眼问花花不语，乱红飞过秋千去”，“可堪孤馆闭春寒，杜鹃声里斜阳暮”，有我之境也。“采菊东篱下，悠然见南山”，“寒波澹澹起，白鸟悠悠下”，无我之境也。有我之境，以我观物，故物皆著我之色彩。无我之境，以物观物，故不知何者为我，何者为物。古人为词，写有我之境者为多，然未始不能写无我之境，此在豪杰之士能自树立耳。

                        境非独谓景物也。喜怒哀乐，亦人心中之一境界。故能写真景物、真感情者，谓之有境界；否则谓之无境界。
                    """.trimIndent(),
                    "卷二 · 人生三境" to """
                        古今之成大事业、大学问者，必经过三种之境界：“昨夜西风凋碧树。独上高楼，望尽天涯路。”此第一境也。“衣带渐宽终不悔，为伊消得人憔悴。”此第二境也。“众里寻他千百度，蓦然回首，那人却在，灯火阑珊处。”此第三境也。此等语皆非大词人不能道。然遽以此意解释诸词，恐为晏、欧诸公所不许也。

                        大家之作，其言情也必沁人心脾，其写景也必豁人耳目。其辞脱口而出，无矫揉妆束之态。以其所见者真，所知者深也。诗词皆然。持此以衡古今之作者，可无大误矣。

                        诗人对宇宙人生，须入乎其内，又须出乎其外。入乎其内，故能写之。出乎其外，故能观之。入乎其内，故有生气。出乎其外，故有高致。
                    """.trimIndent(),
                    "卷三 · 隔与不隔" to """
                        问“隔”与“不隔”之别，曰：陶、谢之诗不隔，延年则稍隔矣。东坡之诗不隔，山谷则稍隔矣。“池塘生春草”、“空梁落燕泥”等二句，妙处唯在不隔。词亦如是。即以一人一词论，如欧阳公《少年游》咏春草上半阕云：“阑干十二独凭春，晴碧远连云。千里万里，二月三月，行色苦愁人。”语语都在目前，便是不隔。至云：“谢家池上，江淹浦畔”，则隔矣。

                        “生年不满百，常怀千岁忧。昼短苦夜长，何不秉烛游？”“服食求神仙，多为药所误。不如饮美酒，被服纨与素。”写情如此，方为不隔。“采菊东篱下，悠然见南山。山气日夕佳，飞鸟相与还。”写景如此，方为不隔。
                    """.trimIndent()
                )
            ),
            StarterSpec(
                id = "starter_littleprince",
                title = "小王子",
                author = "圣埃克苏佩里",
                palette = 1,
                chapters = listOf(
                    "第一章 · 沙漠里的相遇" to """
                        当我还只有六岁的时候，在一本描写原始森林的名叫《真实的故事》的书中，看到了一幅精彩的插画，画的是一条蟒蛇正在吞食一只大野兽。

                        大人们劝我把这些画着开着肚皮的、或闭着肚皮的蟒蛇的图画放到一边，还是把兴趣放在地理、历史、算术、语法上。就这样，在六岁的那年，我就放弃了当画家这一美好的职业。大人们从来不会自己弄懂任何事情，总是要小孩不断地给他们解释，这真叫孩子们腻烦。

                        我就这样孤独地生活着，没有一个能真正谈得来的人，一直到六年前在撒哈拉沙漠上发生了那次故障。我的发动机里有个东西坏了。当时由于既没有机械师也没有旅客，我就试图独自完成这个困难的维修工作。

                        第一天晚上我就睡在沙地上，周围上千英里之内没有人烟。你们可以想象得到，当黎明时分，一个奇特的小声音把我唤醒时，我是多么吃惊。那个声音说道：“请你给我画一只绵羊，好吗？”
                    """.trimIndent(),
                    "第二章 · B612号小行星与玫瑰" to """
                        我很快就进一步了解了那朵花儿。在小王子的星球上，过去一直都生长着一些只有一层花瓣的、非常简单的花儿，它们占的地方极小，从来也不打扰任何人。早晨它们在草丛中绽开，晚上就凋谢了。

                        然而这朵花却是不知从哪里飘来的一颗种子发芽长出来的。小王子极为精心地照料着这株与众不同的幼芽。当她在绿色的房间里精心打扮了好多天之后，终于在一个清晨，恰恰在太阳升起的时候，露出了她的芳容。

                        “我刚刚睡醒，真对不起，我的头发还是乱蓬蓬的……”小王子这时再也控制不住自己的爱慕之情：“你真美啊！”花儿温柔地回答道：“是吧，我是与太阳同时诞生的……”

                        其实，我不该听信她的话，绝不该听信那些花儿的话，只需要看看她们，闻闻她们的芬芳就足够了。当时我还不懂得怎么去爱她。
                    """.trimIndent(),
                    "第三章 · 狐狸关于驯养的秘密" to """
                        就在这当儿，跑来了一只狐狸。“你好。”狐狸说。“你好。”小王子很有礼貌地回答道。他转过身来，但什么也没有看到。“我在这儿，在苹果树下。”那个声音说。

                        “来和我一起玩吧，”小王子建议道，“我很伤心……”“我不能和你一起玩，”狐狸说，“我还没有被驯养呢。”“啊！真对不起。”小王子说。思索了一会儿，他又问道：“什么叫‘驯养’呀？”

                        “这是已经早就被人遗忘了的事情，”狐狸说，“它的意思就是‘建立联系’。对我来说，你还只是一个小男孩，就像其他千万个小男孩一样。我不需要你。你也同样用不着我。不过，如果你驯养了我，我们就互相不可缺少了。对我来说，你就是世界上唯一的了；我对你来说，也是世界上唯一的了。”

                        告别的时候，狐狸送给小王子一个秘密：“很简单：只有用心才能看得清。实质性的东西，用眼睛是看不见的。正因为你为你的玫瑰花费了时间，这才使你的玫瑰变得如此重要。”
                    """.trimIndent()
                )
            ),
            StarterSpec(
                id = "starter_hutian",
                title = "陶庵梦忆",
                author = "张岱",
                palette = 2,
                chapters = listOf(
                    "卷一 · 湖心亭看雪" to """
                        崇祯五年十二月，余住西湖。大雪三日，湖中人鸟声俱绝。

                        是日更定矣，余拏一小舟，拥毳衣炉火，独往湖心亭看雪。雾凇沆砀，天与云与山与水，上下一白。湖上影子，惟长堤一痕、湖心亭一点、与余舟一芥、舟中人两三粒而已。

                        到亭上，有两人铺毡对坐，一童子烧酒炉正沸。见余，大喜曰：“湖中焉得更有此人！”拉余同饮。余强饮三大白而别。问其姓氏，是金陵人，客此。及下船，舟子喃喃曰：“莫说相公痴，更有痴似相公者！”
                    """.trimIndent(),
                    "卷二 · 西湖七月半" to """
                        西湖七月半，一无可看，止可看看七月半之人。看七月半之人，以五类看之。

                        其一，楼船箫鼓，峨冠盛筵，灯火优傒，声光相乱，名为看月而实不见月者，看之；其二，亦船亦楼，名娃闺秀，携及童娈，笑啼杂之，环坐露台，左右盼望，身在月下而实不看月者，看之。

                        吾辈纵舟，酣睡于十里荷花之中，香气拍人，清梦甚惬。待月升中天，避喧就寂，烹茶细酌，月色如银，水波不兴，此方为真正识西湖之月者也。
                    """.trimIndent()
                )
            )
        )

        return starters.mapIndexed { idx, spec ->
            val (refs, totalChars) = writeBookChapters(
                bookId = spec.id,
                rawChapters = spec.chapters.map { Triple(it.first, 0, it.second) }
            )
            BookItem(
                id = spec.id,
                sha256 = "seed_sha256_${spec.id}",
                title = spec.title,
                author = spec.author,
                format = BookFormat.EPUB,
                addedAt = now - idx * 60_000L,
                lastReadAt = now - idx * 60_000L,
                progress = if (idx == 0) 0.18f else 0f,
                totalChars = totalChars,
                paletteIndex = spec.palette,
                chapters = refs
            )
        }
    }

    private data class StarterSpec(
        val id: String,
        val title: String,
        val author: String,
        val palette: Int,
        val chapters: List<Pair<String, String>>
    )
}
