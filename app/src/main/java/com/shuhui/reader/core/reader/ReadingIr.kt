package com.shuhui.reader.core.reader

import androidx.compose.runtime.Immutable

/**
 * 轻量结构化块类型（借鉴 Torto 的 parser → Reading IR → layout → renderer 思想）：
 * - 对新导入 EPUB/HTML 直接保留语义标签
 * - 对已导入纯文本老书自动启发式识别标题/引文/代码/脚注，零迁移成本
 */
enum class ReadingBlockKind {
    PARAGRAPH,
    HEADING,
    QUOTE,
    CODE,
    FOOTNOTE
}

@Immutable
data class ReadingBlock(
    val index: Int,
    val kind: ReadingBlockKind,
    val text: String,
    val sentences: List<String> = emptyList()
)

object ReadingIrParser {
    const val MARKER_HEADING = "⟦H⟧"
    const val MARKER_QUOTE = "⟦Q⟧"
    const val MARKER_CODE = "⟦C⟧"
    const val MARKER_FOOTNOTE = "⟦F⟧"

    private val ALL_MARKERS = listOf(MARKER_HEADING, MARKER_QUOTE, MARKER_CODE, MARKER_FOOTNOTE)
    private val FOOTNOTE_LINE_REGEX = Regex("""^(?:[①-⑳]|\[[0-9]{1,3}\]|（[0-9]{1,3}）|\([0-9]{1,3}\)|注\s*[：:]|注释\s*[：:]|\*\s*)""")
    private val SENTENCE_END_CHARS = setOf('。', '！', '？', '；', '!', '?', ';', '…')
    private val TRAILING_CLOSERS = setOf('”', '’', '」', '』', '》', '）', ')', '"', '\'', ']', '】')

    /**
     * 剥离结构标记，返回纯文本（供 AI 梳理、全文检索、听书朗读使用）
     */
    fun stripMarkers(raw: String): String {
        var s = raw.trim()
        for (m in ALL_MARKERS) {
            if (s.startsWith(m)) {
                s = s.removePrefix(m).trimStart()
                break
            }
        }
        return s
    }

    /**
     * 将章节原始文本解析为结构化 ReadingBlock 列表
     */
    fun parseChapter(rawChapterText: String): List<ReadingBlock> {
        val rawLines = rawChapterText.split(Regex("\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (rawLines.isEmpty()) {
            return listOf(
                ReadingBlock(
                    index = 0,
                    kind = ReadingBlockKind.PARAGRAPH,
                    text = "（本章暂无文本内容）",
                    sentences = listOf("（本章暂无文本内容）")
                )
            )
        }
        return rawLines.mapIndexed { idx, line ->
            val (kind, clean) = when {
                line.startsWith(MARKER_HEADING) -> ReadingBlockKind.HEADING to line.removePrefix(MARKER_HEADING).trim()
                line.startsWith(MARKER_QUOTE) -> ReadingBlockKind.QUOTE to line.removePrefix(MARKER_QUOTE).trim()
                line.startsWith(MARKER_CODE) -> ReadingBlockKind.CODE to line.removePrefix(MARKER_CODE).trim()
                line.startsWith(MARKER_FOOTNOTE) -> ReadingBlockKind.FOOTNOTE to line.removePrefix(MARKER_FOOTNOTE).trim()
                line.startsWith("> ") && line.length > 3 -> ReadingBlockKind.QUOTE to line.removePrefix("> ").trim()
                line.startsWith("```") -> ReadingBlockKind.CODE to line.removePrefix("```").removeSuffix("```").trim()
                FOOTNOTE_LINE_REGEX.containsMatchIn(line) && line.length <= 260 -> ReadingBlockKind.FOOTNOTE to line
                idx == 0 && line.length in 2..36 && !line.endsWith("。") && !line.endsWith(".") && !line.endsWith("，") ->
                    ReadingBlockKind.HEADING to line
                else -> ReadingBlockKind.PARAGRAPH to line
            }
            val finalText = clean.ifBlank { line }
            ReadingBlock(
                index = idx,
                kind = kind,
                text = finalText,
                sentences = splitSentences(finalText)
            )
        }
    }

    /**
     * 中英混排断句（供语阅式「听着读、读着听」逐句高亮与无缝进度衔接使用）
     */
    fun splitSentences(text: String): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= 24) return listOf(clean)

        val result = ArrayList<String>()
        val buf = StringBuilder()
        var i = 0
        while (i < clean.length) {
            val ch = clean[i]
            buf.append(ch)
            val isAsciiPeriod = ch == '.' && (i + 1 >= clean.length || clean[i + 1] == ' ' || clean[i + 1] in TRAILING_CLOSERS)
            val isAbbrev = isAsciiPeriod && buf.length <= 5
            if ((ch in SENTENCE_END_CHARS || (isAsciiPeriod && !isAbbrev))) {
                while (i + 1 < clean.length && (clean[i + 1] in SENTENCE_END_CHARS || clean[i + 1] in TRAILING_CLOSERS)) {
                    i++
                    buf.append(clean[i])
                }
                val seg = buf.toString().trim()
                if (seg.isNotEmpty()) result.add(seg)
                buf.setLength(0)
            }
            i++
        }
        val tail = buf.toString().trim()
        if (tail.isNotEmpty()) {
            if (tail.length <= 4 && result.isNotEmpty()) {
                result[result.lastIndex] = result.last() + tail
            } else {
                result.add(tail)
            }
        }
        return result.ifEmpty { listOf(clean) }
    }
}
