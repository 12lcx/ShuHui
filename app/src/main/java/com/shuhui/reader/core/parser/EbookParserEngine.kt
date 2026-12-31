package com.shuhui.reader.core.parser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import com.shuhui.reader.core.model.BOOK_COVER_PALETTES
import com.shuhui.reader.core.model.BookFormat
import com.shuhui.reader.core.model.BookItem
import com.shuhui.reader.core.store.ShuHuiStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import kotlin.math.abs

/**
 * 14 种格式全能电子书导入与解析引擎：
 * 支持 EPUB/TXT/MD/DOC/DOCX/PDF/FB2/MOBI/AZW/PRC/PDB/HTML/XHTML/CBZ
 * - 150MB 文件体积上限保护
 * - 流式 SHA-256 去重
 * - 自动编码识别 (UTF-8 / GB18030 / UTF-16LE / UTF-16BE)
 * - 封面提取与主色调自动取色
 * - 写入 RandomAccessFile 章节偏移文件
 */
class EbookParserEngine(
    private val context: Context,
    private val storage: ShuHuiStorage
) {
    companion object {
        const val MAX_BOOK_BYTES = 150L * 1024L * 1024L // 150MB 上限
    }

    sealed class ImportOutcome {
        data class Success(val book: BookItem) : ImportOutcome()
        data class Duplicate(val existingTitle: String) : ImportOutcome()
        data class Error(val reason: String) : ImportOutcome()
    }

    data class BatchImportReport(
        val imported: List<BookItem>,
        val duplicateCount: Int,
        val unsupportedCount: Int,
        val errorMessages: List<String>
    )

    suspend fun importFromUri(
        uri: Uri,
        existingSha256Map: Map<String, String>,
        fallbackFileName: String? = null
    ): ImportOutcome = withContext(Dispatchers.IO) {
        runCatching {
            // 持久化读取权限记录
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            val meta = queryUriNameAndSize(uri)
            val fileName = meta.first.ifBlank { fallbackFileName ?: "未命名书籍.txt" }
            val declaredSize = meta.second
            if (declaredSize > MAX_BOOK_BYTES) {
                return@withContext ImportOutcome.Error("《$fileName》超过 150MB 上限")
            }

            val format = BookFormat.fromFileName(fileName)
                ?: sniffFormatFromUri(uri, fileName)
                ?: return@withContext ImportOutcome.Error("不支持的文件格式：$fileName")

            // 拷贝到临时文件同时流式计算 SHA-256 并严格守卫 150MB 上限
            val tmp = storage.tempFile("imp")
            try {
                val sha = copyAndHashStream(uri, tmp)
                val dupTitle = existingSha256Map[sha]
                if (dupTitle != null) {
                    tmp.delete()
                    return@withContext ImportOutcome.Duplicate(dupTitle)
                }
                val parsed = parseLocalFileToBook(tmp, fileName, format, sha)
                tmp.delete()
                parsed
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }.getOrElse { e ->
            ImportOutcome.Error("解析失败：${e.message?.take(80) ?: "未知错误"}")
        }
    }

    suspend fun importLocalFile(
        file: File,
        displayName: String,
        existingSha256Map: Map<String, String>
    ): ImportOutcome = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext ImportOutcome.Error("文件不存在")
        if (file.length() > MAX_BOOK_BYTES) return@withContext ImportOutcome.Error("文件超过 150MB 上限")
        val format = BookFormat.fromFileName(displayName)
            ?: BookFormat.fromFileName(file.name)
            ?: return@withContext ImportOutcome.Error("不支持的格式：$displayName")

        val sha = computeFileSha256(file)
        existingSha256Map[sha]?.let { return@withContext ImportOutcome.Duplicate(it) }
        parseLocalFileToBook(file, displayName, format, sha)
    }

    suspend fun importFolderBatch(
        treeUri: Uri,
        existingSha256Map: Map<String, String>,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): BatchImportReport = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext BatchImportReport(emptyList(), 0, 0, listOf("无法访问所选文件夹"))

        val candidateFiles = mutableListOf<DocumentFile>()
        var unsupported = 0
        fun collect(dir: DocumentFile, depth: Int) {
            if (depth > 4) return
            dir.listFiles().forEach { child ->
                if (child.isDirectory) {
                    collect(child, depth + 1)
                } else if (child.isFile) {
                    val name = child.name.orEmpty()
                    if (BookFormat.fromFileName(name) != null) {
                        candidateFiles.add(child)
                    } else {
                        unsupported++
                    }
                }
            }
        }
        collect(rootDoc, 0)

        val imported = mutableListOf<BookItem>()
        val runningShas = LinkedHashMap(existingSha256Map)
        var duplicates = 0
        val errors = mutableListOf<String>()

        candidateFiles.forEachIndexed { index, doc ->
            onProgress(index + 1, candidateFiles.size)
            when (val res = importFromUri(doc.uri, runningShas, doc.name)) {
                is ImportOutcome.Success -> {
                    imported.add(res.book)
                    runningShas[res.book.sha256] = res.book.title
                }
                is ImportOutcome.Duplicate -> duplicates++
                is ImportOutcome.Error -> errors.add(res.reason)
            }
        }
        BatchImportReport(imported, duplicates, unsupported, errors)
    }

    private fun parseLocalFileToBook(
        file: File,
        originalName: String,
        format: BookFormat,
        sha256: String
    ): ImportOutcome {
        val bookId = "bk_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val baseTitle = originalName.substringBeforeLast('.').trim().ifBlank { "未命名藏书" }

        val parsed = when (format) {
            BookFormat.TXT, BookFormat.MD -> parsePlainTextOrMarkdown(file, baseTitle, format == BookFormat.MD)
            BookFormat.HTML, BookFormat.XHTML -> parseHtmlFile(file, baseTitle)
            BookFormat.EPUB -> parseEpubFile(file, bookId, baseTitle)
            BookFormat.FB2 -> parseFb2File(file, bookId, baseTitle)
            BookFormat.DOCX -> parseDocxFile(file, baseTitle)
            BookFormat.DOC -> parseLegacyDocFile(file, baseTitle)
            BookFormat.MOBI, BookFormat.AZW, BookFormat.PRC, BookFormat.PDB -> parsePalmMobiFile(file, baseTitle)
            BookFormat.PDF -> parsePdfFile(file, bookId, baseTitle)
            BookFormat.CBZ -> parseCbzFile(file, bookId, baseTitle)
        }

        val finalChapters = parsed.chapters.ifEmpty {
            listOf(Triple("正文", 0, "（本书为图片或固定版面内容，可直接翻页阅览）"))
        }
        val (refs, totalChars) = storage.writeBookChapters(bookId, finalChapters)
        val paletteIdx = abs(parsed.title.hashCode()) % BOOK_COVER_PALETTES.size
        val extractedColor = parsed.coverPath?.let { extractDominantCoverColor(it) }

        val book = BookItem(
            id = bookId,
            sha256 = sha256,
            title = parsed.title.ifBlank { baseTitle },
            author = parsed.author.ifBlank { "佚名" },
            format = format,
            addedAt = System.currentTimeMillis(),
            lastReadAt = System.currentTimeMillis(),
            totalChars = totalChars,
            paletteIndex = paletteIdx,
            customCoverColorArgb = extractedColor,
            coverImagePath = parsed.coverPath,
            defaultCoverImagePath = parsed.coverPath,
            sourceFilePath = parsed.keptSourcePath,
            isFixedLayout = parsed.isFixedLayout,
            chapters = refs
        )
        return ImportOutcome.Success(book)
    }

    private data class ParsedBookPayload(
        val title: String,
        val author: String,
        val chapters: List<Triple<String, Int, String>>,
        val coverPath: String? = null,
        val keptSourcePath: String? = null,
        val isFixedLayout: Boolean = false
    )

    // ==================== TXT / MD 解析（自动编码探测 + 智能分章） ====================

    private fun parsePlainTextOrMarkdown(file: File, fallbackTitle: String, isMarkdown: Boolean): ParsedBookPayload {
        val rawBytes = file.readBytes()
        val charset = detectCharset(rawBytes)
        val fullText = String(rawBytes, charset)
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        val chapters = splitTextIntoChapters(fullText, isMarkdown)
        return ParsedBookPayload(
            title = fallbackTitle,
            author = extractAuthorFromHeader(fullText) ?: "本地导入",
            chapters = chapters
        )
    }

    private fun splitTextIntoChapters(text: String, isMarkdown: Boolean): List<Triple<String, Int, String>> {
        val chapterRegex = if (isMarkdown) {
            Regex("""^(#{1,3})\s+(.+)$""", RegexOption.MULTILINE)
        } else {
            Regex(
                """^\s*((?:第[零一二三四五六七八九十百千万0-9]+[章节回卷集部篇幕]|卷[零一二三四五六七八九十0-9]+|Chapter\s+\d+|序章|楔子|前言|引子|后记|番外)[^\n]{0,38})$""",
                setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
            )
        }

        val matches = chapterRegex.findAll(text).toList()
        if (matches.size >= 2) {
            val result = mutableListOf<Triple<String, Int, String>>()
            val preText = text.substring(0, matches.first().range.first).trim()
            if (preText.length > 40) {
                result.add(Triple("序言 / 前言", 0, preText))
            }
            for (i in matches.indices) {
                val m = matches[i]
                val level = if (isMarkdown) (m.groupValues[1].length - 1).coerceIn(0, 2) else 0
                val title = (if (isMarkdown) m.groupValues[2] else m.groupValues[1]).trim()
                val start = m.range.last + 1
                val end = if (i + 1 < matches.size) matches[i + 1].range.first else text.length
                val body = text.substring(start.coerceAtMost(end), end).trim()
                if (body.isNotEmpty()) {
                    result.add(Triple(title, level, cleanMarkdownSyntax(body, isMarkdown)))
                }
            }
            if (result.isNotEmpty()) return result
        }

        // 无明显章回标题时按约 6000 字自然段切分，确保大文件翻页与 AI 梳理体验流畅
        val chunkSize = 6000
        if (text.length <= chunkSize + 1500) {
            return listOf(Triple("正文", 0, cleanMarkdownSyntax(text, isMarkdown)))
        }
        val chunks = mutableListOf<Triple<String, Int, String>>()
        var start = 0
        var part = 1
        while (start < text.length) {
            var end = (start + chunkSize).coerceAtMost(text.length)
            if (end < text.length) {
                val nl = text.indexOf('\n', end)
                if (nl in end..(end + 800)) end = nl + 1
            }
            val slice = text.substring(start, end).trim()
            if (slice.isNotEmpty()) {
                chunks.add(Triple("第 $part 节", 0, cleanMarkdownSyntax(slice, isMarkdown)))
                part++
            }
            start = end
        }
        return chunks
    }

    private fun cleanMarkdownSyntax(s: String, isMd: Boolean): String {
        if (!isMd) return s
        return s.replace(Regex("""\*\*(.+?)\*\*"""), "$1")
            .replace(Regex("""`([^`]+)`"""), "$1")
    }

    // ==================== EPUB 标准解析 ====================

    private fun parseEpubFile(file: File, bookId: String, fallbackTitle: String): ParsedBookPayload {
        ZipFile(file).use { zip ->
            val entriesByPath = zip.entries().asSequence().associateBy { it.name.replace('\\', '/') }
            val containerXml = entriesByPath["META-INF/container.xml"]?.let {
                zip.getInputStream(it).readBytes().toString(Charsets.UTF_8)
            }
            val opfPath = containerXml?.let { xml ->
                Jsoup.parse(xml, "", Parser.xmlParser()).selectFirst("rootfile")?.attr("full-path")
            } ?: entriesByPath.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

            if (opfPath == null || !entriesByPath.containsKey(opfPath)) {
                return parseZipHtmlFallback(zip, fallbackTitle)
            }

            val opfDir = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            val opfXml = zip.getInputStream(entriesByPath.getValue(opfPath)).readBytes().toString(Charsets.UTF_8)
            val opfDoc = Jsoup.parse(opfXml, "", Parser.xmlParser())

            val title = opfDoc.selectFirst("dc|title, title")?.text()?.trim().orEmpty().ifBlank { fallbackTitle }
            val author = opfDoc.selectFirst("dc|creator, creator")?.text()?.trim().orEmpty().ifBlank { "佚名" }

            // Manifest id -> href
            val manifest = LinkedHashMap<String, Pair<String, String>>()
            opfDoc.select("manifest > item").forEach { item ->
                val id = item.attr("id")
                val href = safeDecodeHref(item.attr("href"))
                val mediaType = item.attr("media-type")
                manifest[id] = resolveZipRelative(opfDir, href) to mediaType
            }

            // 提取封面图片
            var savedCoverPath: String? = null
            val metaCoverId = opfDoc.selectFirst("meta[name=cover]")?.attr("content")
            val coverItemPath = metaCoverId?.let { manifest[it]?.first }
                ?: opfDoc.selectFirst("manifest > item[properties*=cover-image]")?.attr("href")?.let { resolveZipRelative(opfDir, safeDecodeHref(it)) }
                ?: manifest.values.firstOrNull { (p, mt) ->
                    mt.startsWith("image/") && p.contains("cover", ignoreCase = true)
                }?.first

            if (coverItemPath != null) {
                findZipEntryIgnoreCase(entriesByPath, coverItemPath)?.let { entry ->
                    val coverOut = storage.coverFile(bookId, "default")
                    runCatching {
                        val bytes = zip.getInputStream(entry).readBytes()
                        val bmp = decodeDownsampledBitmap(bytes, maxEdge = 840)
                        if (bmp != null) {
                            FileOutputStream(coverOut).use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
                            bmp.recycle()
                            savedCoverPath = coverOut.absolutePath
                        }
                    }
                }
            }

            // 双源合并目录：EPUB 3 nav.xhtml + EPUB 2 toc.ncx（完整保留多级合订本树与 #anchor 锚点子章节）
            data class TocRef(val title: String, val level: Int, val filePath: String, val fragment: String)
            fun safeDecode(s: String): String = safeDecodeHref(s)

            // 1. 解析 EPUB 3 nav.xhtml
            val navEntries = mutableListOf<TocRef>()
            val navItemHref = opfDoc.selectFirst("manifest > item[properties*=nav]")?.attr("href")
            if (!navItemHref.isNullOrBlank()) {
                val navPath = resolveZipRelative(opfDir, safeDecode(navItemHref))
                findZipEntryIgnoreCase(entriesByPath, navPath)?.let { navEntry ->
                    val navRaw = zip.getInputStream(navEntry).readBytes()
                    val navDoc = Jsoup.parse(String(navRaw, detectCharset(navRaw)))
                    val navBase = navPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                    val tocNav = navDoc.selectFirst("nav[epub|type~=toc], nav[role=doc-toc], nav")
                    fun walkNavList(ol: org.jsoup.nodes.Element, level: Int) {
                        ol.children().filter { it.tagName().equals("li", true) }.forEach { li ->
                            val a = li.children().firstOrNull { it.tagName().equals("a", true) }
                                ?: li.selectFirst("a")
                            if (a != null) {
                                val label = a.text().trim()
                                val hrefRaw = a.attr("href").trim()
                                val hrefFile = hrefRaw.substringBefore('#')
                                val frag = hrefRaw.substringAfter('#', "")
                                if (label.isNotBlank() && hrefFile.isNotBlank()) {
                                    val full = resolveZipRelative(navBase, safeDecode(hrefFile))
                                    navEntries.add(TocRef(label, level.coerceIn(0, 3), full, safeDecode(frag)))
                                }
                            }
                            li.children().filter { it.tagName().equals("ol", true) }.forEach { childOl ->
                                walkNavList(childOl, level + 1)
                            }
                        }
                    }
                    tocNav?.selectFirst("ol")?.let { walkNavList(it, 0) }
                }
            }

            // 2. 解析 EPUB 2 toc.ncx
            val ncxEntries = mutableListOf<TocRef>()
            val ncxPath = manifest.values.firstOrNull { it.second.contains("dtbncx") || it.first.endsWith(".ncx", true) }?.first
            if (ncxPath != null) {
                findZipEntryIgnoreCase(entriesByPath, ncxPath)?.let { ncxEntry ->
                    val ncxDoc = Jsoup.parse(zip.getInputStream(ncxEntry).readBytes().toString(Charsets.UTF_8), "", Parser.xmlParser())
                    val ncxBase = ncxPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                    fun walkNavPoints(parent: org.jsoup.nodes.Element, level: Int) {
                        parent.children().filter { it.tagName().equals("navPoint", true) }.forEach { np ->
                            val label = np.selectFirst("navLabel > text")?.text()?.trim().orEmpty()
                            val srcRaw = np.selectFirst("content")?.attr("src")?.trim().orEmpty()
                            val srcFile = srcRaw.substringBefore('#')
                            val frag = srcRaw.substringAfter('#', "")
                            if (srcFile.isNotBlank() && label.isNotBlank()) {
                                val full = resolveZipRelative(ncxBase, safeDecode(srcFile))
                                ncxEntries.add(TocRef(label, level.coerceIn(0, 3), full, safeDecode(frag)))
                            }
                            walkNavPoints(np, level + 1)
                        }
                    }
                    ncxDoc.selectFirst("navMap")?.let { walkNavPoints(it, 0) }
                }
            }

            // 优先采用“更有层级结构且条目完整”的一套（避免扁平 nav.xhtml 覆盖掉带多级书名的 toc.ncx！）
            val navNestedCount = navEntries.count { it.level > 0 }
            val ncxNestedCount = ncxEntries.count { it.level > 0 }
            val preferNav = when {
                navEntries.isEmpty() -> false
                ncxEntries.isEmpty() -> true
                navNestedCount > ncxNestedCount && navEntries.size >= ncxEntries.size / 2 -> true
                ncxNestedCount > navNestedCount && ncxEntries.size >= navEntries.size / 2 -> false
                else -> navEntries.size >= ncxEntries.size
            }
            val primaryToc = if (preferNav) navEntries else ncxEntries
            val secondaryToc = if (preferNav) ncxEntries else navEntries
            val seenTocKeys = HashSet<String>()
            val mergedTocByFile = LinkedHashMap<String, MutableList<TocRef>>()
            (primaryToc + secondaryToc).forEach { ref ->
                val normFile = ref.filePath.lowercase()
                val key = "$normFile#${ref.fragment.lowercase()}"
                if (seenTocKeys.add(key)) {
                    mergedTocByFile.getOrPut(normFile) { mutableListOf() }.add(ref)
                }
            }

            // 按 spine 顺序读取正文；同文件多 #anchor 自动切片，短分册扉页（如《长安的荔枝》）不再被丢弃
            val chapters = mutableListOf<Triple<String, Int, String>>()
            val spineRefs = opfDoc.select("spine > itemref").map { it.attr("idref") }
            spineRefs.forEach { idRef ->
                val itemPath = manifest[idRef]?.first ?: return@forEach
                val entry = findZipEntryIgnoreCase(entriesByPath, itemPath) ?: return@forEach
                val html = zip.getInputStream(entry).readBytes().let { String(it, detectCharset(it)) }
                val fileTocList = mergedTocByFile[itemPath.lowercase()].orEmpty()
                val anchoredRefs = fileTocList.filter { it.fragment.isNotBlank() }.distinctBy { it.fragment }

                if (anchoredRefs.size >= 2) {
                    val doc = Jsoup.parse(html)
                    val bodyEl = doc.body()
                    val anchorIdSet = anchoredRefs.map { it.fragment }.toSet()
                    val anchorMap = anchoredRefs.associateBy { it.fragment }

                    var curTitle = fileTocList.firstOrNull { it.fragment.isBlank() }?.title ?: anchoredRefs.first().title
                    var curLevel = fileTocList.firstOrNull { it.fragment.isBlank() }?.level ?: anchoredRefs.first().level
                    val buf = StringBuilder()

                    fun flushAnchorChapter() {
                        val txt = buf.toString().trim()
                        if (txt.isNotEmpty()) {
                            chapters.add(Triple(curTitle, curLevel, txt))
                        }
                        buf.clear()
                    }

                    // 深度遍历块级节点，遇到目录锚点 ID 即切分为独立章节
                    fun walkDom(node: org.jsoup.nodes.Element) {
                        val nid = node.id()
                        if (nid.isNotBlank() && nid in anchorIdSet) {
                            flushAnchorChapter()
                            anchorMap[nid]?.let { r ->
                                curTitle = r.title
                                curLevel = r.level
                            }
                        }
                        val children = node.children()
                        if (children.isEmpty() || node.tagName().lowercase() in setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote")) {
                            val line = node.text().trim()
                            if (line.isNotEmpty()) {
                                buf.append(line).append("\n\n")
                            }
                            // 仍检查子元素内是否嵌有 anchor id
                            children.forEach { child ->
                                val cid = child.id()
                                if (cid.isNotBlank() && cid in anchorIdSet) {
                                    anchorMap[cid]?.let { r ->
                                        curTitle = r.title
                                        curLevel = r.level
                                    }
                                }
                            }
                        } else {
                            children.forEach { walkDom(it) }
                        }
                    }
                    walkDom(bodyEl)
                    flushAnchorChapter()
                } else {
                    val (heading, text) = extractCleanTextFromHtml(html)
                    val mapped = fileTocList.firstOrNull()
                    if (mapped != null && text.isNotBlank()) {
                        // 目录里明确存在的分册扉页/序言，即使只有几个字也保留；
                        // 若目录名为 "Contents"/"未知"/"目录" 等占位符，自动用网页真实标题/正文首行短标题还原！
                        val rawTitle = mapped.title.trim()
                        val resolvedTitle = if (rawTitle.isBlank() || isPlaceholderTocTitle(rawTitle)) {
                            heading.takeIf { it.isNotBlank() && !isPlaceholderTocTitle(it) }
                                ?: text.lineSequence().map { it.trim() }.firstOrNull { it.length in 2..28 && !isPlaceholderTocTitle(it) }
                                ?: rawTitle.ifBlank { "第 ${chapters.size + 1} 节" }
                        } else {
                            rawTitle
                        }
                        chapters.add(Triple(resolvedTitle, mapped.level, text))
                    } else if (text.length >= 12) {
                        val fallbackH = heading.takeIf { it.isNotBlank() && !isPlaceholderTocTitle(it) }
                            ?: text.lineSequence().map { it.trim() }.firstOrNull { it.length in 2..28 && !isPlaceholderTocTitle(it) }
                            ?: "第 ${chapters.size + 1} 节"
                        chapters.add(Triple(fallbackH, 0, text))
                    }
                }
            }

            if (chapters.isEmpty()) {
                return parseZipHtmlFallback(zip, title)
            }
            // 若解析出的目录全部是扁平 level=0 且存在“部/卷/册”标题，自动推断两级可折叠树，确保合订本始终可折叠
            val finalChapters = if (chapters.size >= 12 && chapters.all { it.second == 0 }) {
                val volRegex = Regex("""^(第[一二三四五六七八九十百千0-9]+[部卷册辑编]|卷[一二三四五六七八九十0-9]+|部[一二三四五六七八九十0-9]+)""")
                val hasVol = chapters.any { volRegex.containsMatchIn(it.first.trim()) }
                if (hasVol) {
                    var insideVol = false
                    chapters.map { (t, _, body) ->
                        if (volRegex.containsMatchIn(t.trim())) {
                            insideVol = true
                            Triple(t, 0, body)
                        } else {
                            Triple(t, if (insideVol) 1 else 0, body)
                        }
                    }
                } else chapters
            } else chapters

            // 持久化保存原 EPUB 文件，确保备份到夸克网盘并还原后完整保留封面、排版与多级目录
            val keptEpubPath = runCatching {
                val dst = storage.sourceFile(bookId, "epub")
                file.copyTo(dst, overwrite = true)
                dst.absolutePath
            }.getOrNull()

            return ParsedBookPayload(
                title = title,
                author = author,
                chapters = finalChapters,
                coverPath = savedCoverPath,
                keptSourcePath = keptEpubPath
            )
        }
    }

    private fun isPlaceholderTocTitle(title: String): Boolean {
        val clean = title.trim().lowercase()
        if (clean.isEmpty()) return true
        if (clean in setOf(
                "contents", "table of contents", "toc", "content",
                "unknown", "untitled", "none", "null", "cover", "index",
                "未知", "目录", "总目录", "无标题", "正文", "封面", "版权页", "版权信息"
            )
        ) return true
        return Regex("""^(section|chapter|part|page|file|text)\s*[\d_\-]+$""").matches(clean)
    }

    private fun parseZipHtmlFallback(zip: ZipFile, fallbackTitle: String): ParsedBookPayload {
        val chapters = mutableListOf<Triple<String, Int, String>>()
        zip.entries().asSequence()
            .filter { !it.isDirectory && (it.name.endsWith(".xhtml", true) || it.name.endsWith(".html", true) || it.name.endsWith(".htm", true)) }
            .sortedBy { it.name }
            .forEach { entry ->
                val raw = zip.getInputStream(entry).readBytes()
                val (h, body) = extractCleanTextFromHtml(String(raw, detectCharset(raw)))
                if (body.length > 20) {
                    chapters.add(Triple(h.ifBlank { "第 ${chapters.size + 1} 节" }, 0, body))
                }
            }
        return ParsedBookPayload(fallbackTitle, "佚名", chapters)
    }

    // ==================== HTML / XHTML 解析 ====================

    private fun parseHtmlFile(file: File, fallbackTitle: String): ParsedBookPayload {
        val bytes = file.readBytes()
        val html = String(bytes, detectCharset(bytes))
        val doc = Jsoup.parse(html)
        val title = doc.title().trim().ifBlank { fallbackTitle }
        val (_, fullText) = extractCleanTextFromHtml(html)
        return ParsedBookPayload(title, "网页文稿", splitTextIntoChapters(fullText, false))
    }

    // ==================== FB2 解析 ====================

    private fun parseFb2File(file: File, bookId: String, fallbackTitle: String): ParsedBookPayload {
        val bytes = file.readBytes()
        val xml = String(bytes, detectCharset(bytes))
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val title = doc.selectFirst("description title-info book-title")?.text()?.trim().orEmpty().ifBlank { fallbackTitle }
        val firstName = doc.selectFirst("description title-info author first-name")?.text()?.trim().orEmpty()
        val lastName = doc.selectFirst("description title-info author last-name")?.text()?.trim().orEmpty()
        val author = "$firstName $lastName".trim().ifBlank { "佚名" }

        var coverPath: String? = null
        doc.selectFirst("binary[content-type*=image]")?.text()?.let { b64 ->
            runCatching {
                val rawImg = Base64.decode(b64.trim(), Base64.DEFAULT)
                val bmp = decodeDownsampledBitmap(rawImg, maxEdge = 840)
                if (bmp != null) {
                    val out = storage.coverFile(bookId, "default")
                    FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
                    bmp.recycle()
                    coverPath = out.absolutePath
                }
            }
        }

        val chapters = mutableListOf<Triple<String, Int, String>>()
        doc.select("body > section").forEachIndexed { idx, sec ->
            val secTitle = sec.selectFirst("> title")?.text()?.trim().orEmpty().ifBlank { "第 ${idx + 1} 章" }
            val paragraphs = sec.select("p").map { it.text().trim() }.filter { it.isNotEmpty() }
            if (paragraphs.isNotEmpty()) {
                chapters.add(Triple(secTitle, 0, paragraphs.joinToString("\n\n")))
            }
        }
        return ParsedBookPayload(title, author, chapters, coverPath = coverPath)
    }

    // ==================== DOCX 与老 DOC 解析 ====================

    private fun parseDocxFile(file: File, fallbackTitle: String): ParsedBookPayload {
        ZipFile(file).use { zip ->
            var author = "文档作者"
            zip.getEntry("docProps/core.xml")?.let { core ->
                val coreDoc = Jsoup.parse(zip.getInputStream(core).readBytes().toString(Charsets.UTF_8), "", Parser.xmlParser())
                author = coreDoc.selectFirst("dc|creator, creator")?.text()?.trim().orEmpty().ifBlank { author }
            }
            val docEntry = zip.getEntry("word/document.xml")
                ?: return ParsedBookPayload(fallbackTitle, author, emptyList())
            val xml = zip.getInputStream(docEntry).readBytes().toString(Charsets.UTF_8)
            val doc = Jsoup.parse(xml, "", Parser.xmlParser())
            val chapters = mutableListOf<Triple<String, Int, String>>()
            var currentTitle = "正文"
            val currentParas = mutableListOf<String>()

            doc.select("w|p, p").forEach { p ->
                val styleVal = p.selectFirst("w|pStyle, pStyle")?.attr("w:val").orEmpty()
                val line = p.select("w|t, t").joinToString("") { it.text() }.trim()
                if (line.isEmpty()) return@forEach
                if (styleVal.contains("Heading", ignoreCase = true) || (line.length <= 32 && line.matches(Regex("""^第[零一二三四五六七八九十百0-9]+[章节篇部].*""")))) {
                    if (currentParas.isNotEmpty()) {
                        chapters.add(Triple(currentTitle, 0, currentParas.joinToString("\n\n")))
                        currentParas.clear()
                    }
                    currentTitle = line
                } else {
                    currentParas.add(line)
                }
            }
            if (currentParas.isNotEmpty()) {
                chapters.add(Triple(currentTitle, 0, currentParas.joinToString("\n\n")))
            }
            return ParsedBookPayload(fallbackTitle, author, chapters)
        }
    }

    private fun parseLegacyDocFile(file: File, fallbackTitle: String): ParsedBookPayload {
        val bytes = file.readBytes()
        // 提取 OLE2 二进制流中的连续可读 UTF-16LE 中文/英文段落及 GB18030 文本段
        val sb = StringBuilder()
        var i = 0
        var runBuf = StringBuilder()
        while (i + 1 < bytes.size) {
            val ch = ((bytes[i + 1].toInt() and 0xFF) shl 8) or (bytes[i].toInt() and 0xFF)
            val isPrintableUnicode = (ch in 0x4E00..0x9FFF) || (ch in 0x3000..0x303F) ||
                (ch in 0xFF00..0xFFEF) || (ch in 0x20..0x7E) || ch == 0x0A || ch == 0x0D
            if (isPrintableUnicode) {
                runBuf.append(if (ch == 0x0D) '\n' else ch.toChar())
                i += 2
            } else {
                if (runBuf.length >= 16 && runBuf.any { it.code in 0x4E00..0x9FFF || it.isLetter() }) {
                    sb.append(runBuf).append("\n")
                }
                runBuf.clear()
                i += 2
            }
        }
        if (runBuf.length >= 16) sb.append(runBuf)
        val extracted = sb.toString().replace(Regex("\n{3,}"), "\n\n").trim()
        val finalBody = extracted.ifBlank {
            String(bytes, detectCharset(bytes)).filter { it == '\n' || it >= ' ' }
        }
        return ParsedBookPayload(fallbackTitle, "Word 文档", splitTextIntoChapters(finalBody, false))
    }

    // ==================== MOBI / AZW / PRC / PDB (PalmDOC LZ77 原生解压解析) ====================

    private fun parsePalmMobiFile(file: File, fallbackTitle: String): ParsedBookPayload {
        val data = file.readBytes()
        if (data.size < 86) return parsePlainTextOrMarkdown(file, fallbackTitle, false)

        val bb = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val rawHeaderName = String(data, 0, 32, Charsets.UTF_8).trim { it <= ' ' || it.code == 0 }
        val numRecords = bb.getShort(76).toInt() and 0xFFFF
        if (numRecords < 2 || 78 + numRecords * 8 > data.size) {
            return parsePlainTextOrMarkdown(file, fallbackTitle, false)
        }

        val offsets = IntArray(numRecords) { idx -> bb.getInt(78 + idx * 8) }
        val rec0Start = offsets[0]
        if (rec0Start < 0 || rec0Start + 16 > data.size) {
            return parsePlainTextOrMarkdown(file, fallbackTitle, false)
        }

        val compression = bb.getShort(rec0Start).toInt() and 0xFFFF
        val textRecCount = (bb.getShort(rec0Start + 8).toInt() and 0xFFFF).coerceAtMost(numRecords - 1)
        var encodingCharset: Charset = Charsets.UTF_8
        var fullTitle = rawHeaderName.ifBlank { fallbackTitle }
        var author = "佚名"

        // 检查 MOBI Header
        if (rec0Start + 24 < data.size && String(data, rec0Start + 16, 4, Charsets.US_ASCII) == "MOBI") {
            val mobiHeaderLen = bb.getInt(rec0Start + 20)
            val textEncoding = if (rec0Start + 32 <= data.size) bb.getInt(rec0Start + 28) else 65001
            encodingCharset = if (textEncoding == 1252) Charset.forName("windows-1252") else Charsets.UTF_8
            if (rec0Start + 92 <= data.size) {
                val fullNameOffset = bb.getInt(rec0Start + 84)
                val fullNameLen = bb.getInt(rec0Start + 88)
                if (fullNameOffset > 0 && fullNameLen in 1..256 && rec0Start + fullNameOffset + fullNameLen <= data.size) {
                    fullTitle = String(data, rec0Start + fullNameOffset, fullNameLen, encodingCharset).trim()
                }
            }
            // 检查 EXTH 作者记录 (Type 100)
            val exthFlags = if (rec0Start + 132 <= data.size) bb.getInt(rec0Start + 128) else 0
            val exthStart = rec0Start + 16 + mobiHeaderLen
            if ((exthFlags and 0x40) != 0 && exthStart + 12 < data.size &&
                String(data, exthStart, 4, Charsets.US_ASCII) == "EXTH"
            ) {
                val exthCount = bb.getInt(exthStart + 8)
                var pos = exthStart + 12
                for (k in 0 until exthCount.coerceAtMost(64)) {
                    if (pos + 8 > data.size) break
                    val rType = bb.getInt(pos)
                    val rLen = bb.getInt(pos + 4)
                    if (rLen < 8 || pos + rLen > data.size) break
                    if (rType == 100) {
                        author = String(data, pos + 8, rLen - 8, encodingCharset).trim()
                    }
                    pos += rLen
                }
            }
        }

        val outBytes = ByteArrayOutputStream()
        for (r in 1..textRecCount) {
            val s = offsets[r]
            val e = if (r + 1 < numRecords) offsets[r + 1] else data.size
            if (s < 0 || e <= s || e > data.size) continue
            val slice = data.copyOfRange(s, e)
            when (compression) {
                1 -> outBytes.write(slice)
                2 -> outBytes.write(decompressPalmDocLz77(slice))
                else -> outBytes.write(slice)
            }
        }
        val decoded = String(outBytes.toByteArray(), encodingCharset)
        val cleanText = if (decoded.contains("<html", true) || decoded.contains("<p", true) || decoded.contains("<div", true)) {
            extractCleanTextFromHtml(decoded).second
        } else {
            decoded
        }
        return ParsedBookPayload(fullTitle.ifBlank { fallbackTitle }, author, splitTextIntoChapters(cleanText, false))
    }

    private fun decompressPalmDocLz77(src: ByteArray): ByteArray {
        var buf = ByteArray((src.size * 2).coerceAtLeast(64))
        var size = 0
        fun appendByte(v: Byte) {
            if (size >= buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
            buf[size++] = v
        }
        var i = 0
        while (i < src.size) {
            val b = src[i].toInt() and 0xFF
            i++
            when {
                b == 0 -> appendByte(0)
                b in 1..8 -> {
                    for (k in 0 until b) {
                        if (i < src.size) appendByte(src[i++])
                    }
                }
                b in 0x09..0x7F -> appendByte(b.toByte())
                b in 0xC0..0xFF -> {
                    appendByte(' '.code.toByte())
                    appendByte((b xor 0x80).toByte())
                }
                else -> { // 0x80..0xBF 回溯引用
                    if (i >= src.size) break
                    val next = src[i++].toInt() and 0xFF
                    val pair = (b shl 8) or next
                    val distance = (pair ushr 3) and 0x07FF
                    val length = (pair and 0x07) + 3
                    if (distance in 1..size) {
                        for (k in 0 until length) {
                            appendByte(buf[size - distance])
                        }
                    }
                }
            }
        }
        return buf.copyOf(size)
    }

    // ==================== PDF 解析（PdfRenderer 首页封面 + 原文件固定版面高清渲染 & 文本提取） ====================

    private fun parsePdfFile(file: File, bookId: String, fallbackTitle: String): ParsedBookPayload {
        val savedPdf = storage.sourceFile(bookId, "pdf")
        file.copyTo(savedPdf, overwrite = true)

        var pageCount = 1
        var coverPath: String? = null
        runCatching {
            ParcelFileDescriptor.open(savedPdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    pageCount = renderer.pageCount.coerceAtLeast(1)
                    if (renderer.pageCount > 0) {
                        renderer.openPage(0).use { page ->
                            val targetW = 480
                            val targetH = (targetW.toFloat() / page.width.coerceAtLeast(1) * page.height).toInt().coerceIn(320, 960)
                            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val out = storage.coverFile(bookId, "default")
                            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
                            bmp.recycle()
                            coverPath = out.absolutePath
                        }
                    }
                }
            }
        }

        // 构建按页目录（阅读器原生支持 PdfRenderer 高清渲染每一页；遵循规格 4.5 固定版面标识）
        val chapters = (0 until pageCount).map { p ->
            Triple("第 ${p + 1} 页", 0, "[PDF_PAGE:$p]")
        }
        return ParsedBookPayload(
            title = fallbackTitle,
            author = "PDF 文档 ($pageCount 页)",
            chapters = chapters,
            coverPath = coverPath,
            keptSourcePath = savedPdf.absolutePath,
            isFixedLayout = true
        )
    }

    // ==================== CBZ 漫画解析 ====================

    private fun parseCbzFile(file: File, bookId: String, fallbackTitle: String): ParsedBookPayload {
        val savedCbz = storage.sourceFile(bookId, "cbz")
        file.copyTo(savedCbz, overwrite = true)
        var coverPath: String? = null
        val imageEntries = mutableListOf<String>()

        ZipFile(savedCbz).use { zip ->
            val imgs = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.lowercase().let { n -> n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") } }
                .sortedBy { it.name }
                .toList()

            imgs.firstOrNull()?.let { firstEntry ->
                runCatching {
                    val bytes = zip.getInputStream(firstEntry).readBytes()
                    val bmp = decodeDownsampledBitmap(bytes, maxEdge = 840)
                    if (bmp != null) {
                        val out = storage.coverFile(bookId, "default")
                        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 88, it) }
                        bmp.recycle()
                        coverPath = out.absolutePath
                    }
                }
            }
            imgs.forEach { imageEntries.add(it.name) }
        }

        val chapters = imageEntries.mapIndexed { idx, entryName ->
            Triple("第 ${idx + 1} 画", 0, "[CBZ_ENTRY:$entryName]")
        }
        return ParsedBookPayload(
            title = fallbackTitle,
            author = "漫画画册 (${imageEntries.size} 页)",
            chapters = chapters,
            coverPath = coverPath,
            keptSourcePath = savedCbz.absolutePath,
            isFixedLayout = true
        )
    }

    // ==================== 工具函数 ====================

    private fun extractCleanTextFromHtml(html: String): Pair<String, String> {
        val doc = Jsoup.parse(html)
        doc.select("script, style, nav").remove()
        val heading = doc.selectFirst("h1, h2, h3, title")?.text()?.trim().orEmpty()
        // 轻量 Reading IR：提取语义块（标题 / 引文 / 代码块 / 脚注 / 段落），避免嵌套重复提取
        val selector = "p, h1, h2, h3, h4, li, blockquote, pre, aside"
        val blocks = doc.select(selector).filter { el ->
            el.select(selector).none { desc -> desc !== el }
        }
        val text = if (blocks.isNotEmpty()) {
            blocks.mapNotNull { el ->
                val raw = el.text().trim()
                if (raw.isEmpty()) return@mapNotNull null
                val tag = el.tagName().lowercase()
                val cls = (el.className() + " " + el.attr("epub:type") + " " + el.attr("role")).lowercase()
                val inQuote = tag == "blockquote" || el.parents().any { it.tagName().equals("blockquote", ignoreCase = true) }
                val isCode = tag == "pre" || el.parents().any { it.tagName().equals("pre", ignoreCase = true) }
                val isFootnote = tag == "aside" || cls.contains("footnote") || cls.contains("endnote") || cls.contains("doc-footnote")
                val prefix = when {
                    isFootnote -> com.shuhui.reader.core.reader.ReadingIrParser.MARKER_FOOTNOTE
                    isCode -> com.shuhui.reader.core.reader.ReadingIrParser.MARKER_CODE
                    inQuote -> com.shuhui.reader.core.reader.ReadingIrParser.MARKER_QUOTE
                    tag == "h1" || tag == "h2" || tag == "h3" || tag == "h4" -> com.shuhui.reader.core.reader.ReadingIrParser.MARKER_HEADING
                    else -> ""
                }
                prefix + raw
            }.joinToString("\n\n")
        } else {
            doc.body().text().trim()
        }
        return heading to text
    }

    private fun safeDecodeHref(raw: String): String {
        if (!raw.contains('%')) return raw
        return runCatching {
            // 保护 '+' 不被 URLDecoder 误转为空格（如 C++_Guide.xhtml）
            java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(raw)
    }

    private fun decodeDownsampledBitmap(bytes: ByteArray, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sample = 1
        while (longest / sample > maxEdge) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun resolveZipRelative(baseDir: String, rel: String): String {
        val combined = (baseDir + rel.removePrefix("/")).split('/')
        val stack = ArrayDeque<String>()
        for (seg in combined) {
            when (seg) {
                "", "." -> {}
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(seg)
            }
        }
        return stack.joinToString("/")
    }

    private fun findZipEntryIgnoreCase(
        map: Map<String, java.util.zip.ZipEntry>,
        path: String
    ): java.util.zip.ZipEntry? {
        return map[path] ?: map.entries.firstOrNull { it.key.equals(path, ignoreCase = true) }?.value
    }

    private fun detectCharset(bytes: ByteArray): Charset {
        if (bytes.size >= 3 && (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB && (bytes[2].toInt() and 0xFF) == 0xBF
        ) return Charsets.UTF_8
        if (bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xFE) {
            return Charsets.UTF_16LE
        }
        if (bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0xFE && (bytes[1].toInt() and 0xFF) == 0xFF) {
            return Charsets.UTF_16BE
        }
        return if (isLikelyValidUtf8(bytes, minOf(bytes.size, 16384))) {
            Charsets.UTF_8
        } else {
            runCatching { Charset.forName("GB18030") }.getOrDefault(Charset.forName("GBK"))
        }
    }

    private fun isLikelyValidUtf8(bytes: ByteArray, limit: Int): Boolean {
        var i = 0
        var invalid = 0
        while (i < limit) {
            val b = bytes[i].toInt() and 0xFF
            when {
                b < 0x80 -> i++
                b in 0xC2..0xDF -> {
                    if (i + 1 < limit && (bytes[i + 1].toInt() and 0xC0) == 0x80) i += 2
                    else { invalid++; i++ }
                }
                b in 0xE0..0xEF -> {
                    if (i + 2 < limit && (bytes[i + 1].toInt() and 0xC0) == 0x80 && (bytes[i + 2].toInt() and 0xC0) == 0x80) i += 3
                    else { invalid++; i++ }
                }
                b in 0xF0..0xF4 -> {
                    if (i + 3 < limit && (bytes[i + 1].toInt() and 0xC0) == 0x80 && (bytes[i + 2].toInt() and 0xC0) == 0x80 && (bytes[i + 3].toInt() and 0xC0) == 0x80) i += 4
                    else { invalid++; i++ }
                }
                else -> { invalid++; i++ }
            }
            if (invalid > 6) return false
        }
        return true
    }

    private fun extractAuthorFromHeader(text: String): String? {
        val head = text.take(600)
        val m = Regex("""(?:作者|著|Author)[：:\s]+([^\n\r]{1,24})""", RegexOption.IGNORE_CASE).find(head)
        return m?.groupValues?.getOrNull(1)?.trim()
    }

    private fun queryUriNameAndSize(uri: Uri): Pair<String, Long> {
        var name = ""
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        if (name.isBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty()
        }
        return name to size
    }

    private fun sniffFormatFromUri(uri: Uri, name: String): BookFormat? {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        return when {
            mime.contains("epub") -> BookFormat.EPUB
            mime.contains("pdf") -> BookFormat.PDF
            mime.contains("markdown") -> BookFormat.MD
            mime.contains("xhtml") -> BookFormat.XHTML
            mime.contains("html") -> BookFormat.HTML
            mime.contains("wordprocessingml") -> BookFormat.DOCX
            mime.contains("msword") -> BookFormat.DOC
            mime.contains("mobi") || mime.contains("amazon.ebook") -> BookFormat.MOBI
            mime.contains("fictionbook") -> BookFormat.FB2
            mime.contains("comicbook") -> BookFormat.CBZ
            mime.startsWith("text/") -> BookFormat.TXT
            name.isNotBlank() -> BookFormat.TXT
            else -> null
        }
    }

    private fun copyAndHashStream(uri: Uri, dest: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(16384)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_BOOK_BYTES) {
                        throw IllegalArgumentException("文件体积超过 150MB 上限")
                    }
                    md.update(buf, 0, read)
                    out.write(buf, 0, read)
                }
            }
        } ?: throw IllegalArgumentException("无法读取文件输入流")
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16384)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 封面自动取色：对封面采样提取协调深色书封主色调
     */
    fun extractDominantCoverColor(imagePath: String): Int? {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bmp = BitmapFactory.decodeFile(imagePath, opts) ?: return null
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            val w = bmp.width
            val h = bmp.height
            for (y in 0 until h step 2) {
                for (x in 0 until w step 2) {
                    val px = bmp.getPixel(x, y)
                    val a = (px ushr 24) and 0xFF
                    if (a < 128) continue
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    // 过滤过曝纯白与死黑，保留有色彩倾向的像素
                    val lum = (r * 299 + g * 587 + b * 114) / 1000
                    if (lum in 22..232) {
                        rSum += r
                        gSum += g
                        bSum += b
                        count++
                    }
                }
            }
            bmp.recycle()
            if (count == 0L) return null
            val r = ((rSum / count) * 0.72).toInt().coerceIn(24, 180)
            val g = ((gSum / count) * 0.72).toInt().coerceIn(24, 180)
            val b = ((bSum / count) * 0.72).toInt().coerceIn(28, 190)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }.getOrNull()
    }
}
