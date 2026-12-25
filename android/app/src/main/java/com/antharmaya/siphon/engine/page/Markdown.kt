package com.antharmaya.siphon.engine.page

/**
 * Markdown to HTML for Siphon's reader: headings, paragraphs, lists (and lists in lists), quotes, code, rules, tables,
 * links, pictures, bold and italics. Small on purpose: notes and kept pages use only these. Raw HTML in the text is
 * shown as text, never run or drawn, so a file can't put anything into the reader.
 */
object Markdown {
    private val HEADING = Regex("""^(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val RULE = Regex("""^\s{0,3}([-*_])(\s*\1){2,}\s*$""")
    private val FENCE = Regex("""^\s{0,3}(```+|~~~+)\s*([\w+-]*)""")
    private val BULLET = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val NUMBER = Regex("""^(\s*)(\d{1,9})[.)]\s+(.*)$""")
    private val QUOTE = Regex("""^\s{0,3}>\s?(.*)$""")
    private val TABLE_RULE = Regex("""^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$""")

    fun html(md: String): String {
        val lines = md.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = StringBuilder()
        var i = 0
        val para = mutableListOf<String>()
        fun flush() { if (para.isNotEmpty()) { out.append("<p>").append(para.joinToString("<br>\n") { inline(it.trim()) }).append("</p>\n"); para.clear() } }
        while (i < lines.size) {
            val line = lines[i]
            val fence = FENCE.find(line)
            when {
                line.isBlank() -> { flush(); i++ }
                fence != null -> {
                    flush()
                    val mark = fence.groupValues[1]
                    val code = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(mark)) code += lines[i++]
                    i++ // the closing fence
                    val lang = fence.groupValues[2].takeIf { it.isNotEmpty() }?.let { " class=\"language-${Readable.escape(it)}\"" }.orEmpty()
                    out.append("<pre><code$lang>").append(Readable.escape(code.joinToString("\n"))).append("</code></pre>\n")
                }
                HEADING.matches(line) -> {
                    flush()
                    val m = HEADING.find(line)!!
                    val n = m.groupValues[1].length
                    out.append("<h$n>").append(inline(m.groupValues[2])).append("</h$n>\n")
                    i++
                }
                RULE.matches(line) -> { flush(); out.append("<hr>\n"); i++ }
                QUOTE.matches(line) -> {
                    flush()
                    val inside = mutableListOf<String>()
                    while (i < lines.size && QUOTE.matches(lines[i])) inside += QUOTE.find(lines[i++])!!.groupValues[1]
                    out.append("<blockquote>\n").append(html(inside.joinToString("\n"))).append("</blockquote>\n")
                }
                BULLET.matches(line) || NUMBER.matches(line) -> {
                    flush()
                    val block = mutableListOf<String>()
                    while (i < lines.size && (BULLET.matches(lines[i]) || NUMBER.matches(lines[i]) || (lines[i].isNotBlank() && lines[i].startsWith("  ") && block.isNotEmpty()))) block += lines[i++]
                    out.append(list(block))
                }
                '|' in line && i + 1 < lines.size && TABLE_RULE.matches(lines[i + 1]) -> {
                    flush()
                    val head = cells(line)
                    val align = cells(lines[i + 1]).map { c -> when { c.startsWith(":") && c.endsWith(":") -> "center"; c.endsWith(":") -> "right"; else -> null } }
                    i += 2
                    out.append("<table><thead><tr>")
                    head.forEachIndexed { k, c -> out.append("<th${align.getOrNull(k)?.let { " style=\"text-align:$it\"" }.orEmpty()}>").append(inline(c)).append("</th>") }
                    out.append("</tr></thead><tbody>\n")
                    while (i < lines.size && '|' in lines[i] && lines[i].isNotBlank()) {
                        out.append("<tr>")
                        cells(lines[i++]).forEachIndexed { k, c -> out.append("<td${align.getOrNull(k)?.let { " style=\"text-align:$it\"" }.orEmpty()}>").append(inline(c)).append("</td>") }
                        out.append("</tr>\n")
                    }
                    out.append("</tbody></table>\n")
                }
                else -> { para += line; i++ }
            }
        }
        flush()
        return out.toString()
    }

    /** Plain text: its paragraphs and its own line breaks, nothing read into it. */
    fun plain(text: String): String = text.replace("\r\n", "\n").split(Regex("""\n\s*\n""")).filter { it.isNotBlank() }
        .joinToString("\n") { p -> "<p>" + p.trim('\n').lines().joinToString("<br>\n") { Readable.escape(it) } + "</p>" }

    private fun cells(row: String): List<String> = row.trim().removePrefix("|").removeSuffix("|").split(Regex("""(?<!\\)\|""")).map { it.trim().replace("\\|", "|") }

    private fun depth(s: String) = s.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 4L else 1L }.toInt()

    /** A list, and any list indented under one of its items. */
    private fun list(block: List<String>): String {
        if (block.isEmpty()) return ""
        val base = depth(block[0])
        val ordered = NUMBER.matches(block[0]) && !BULLET.matches(block[0])
        val start = if (ordered) NUMBER.find(block[0])!!.groupValues[2].toIntOrNull()?.takeIf { it != 1 }?.let { " start=\"$it\"" }.orEmpty() else ""
        val out = StringBuilder(if (ordered) "<ol$start>\n" else "<ul>\n")
        var i = 0
        while (i < block.size) {
            val line = block[i]
            val m = BULLET.find(line) ?: NUMBER.find(line)
            val text = if (m == null) line.trim() else if (BULLET.matches(line)) m.groupValues[2] else m.groupValues[3]
            i++
            val under = mutableListOf<String>()
            while (i < block.size && depth(block[i]) > base) under += block[i++]
            val task = Regex("""^\[([ xX])]\s+(.*)$""").find(text)
            val shown = if (task != null) (if (task.groupValues[1].isBlank()) "\u2610 " else "\u2611 ") + inline(task.groupValues[2]) else inline(text)
            out.append("<li>").append(shown)
            val nested = under.filter { BULLET.matches(it) || NUMBER.matches(it) }
            if (nested.isNotEmpty()) out.append("\n").append(list(under.dropWhile { !(BULLET.matches(it) || NUMBER.matches(it)) }))
            else if (under.isNotEmpty()) out.append(" ").append(under.joinToString(" ") { inline(it.trim()) })
            out.append("</li>\n")
        }
        return out.append(if (ordered) "</ol>\n" else "</ul>\n").toString()
    }

    private val CODE = Regex("""`([^`]+)`""")
    private val IMAGE = Regex("""!\[([^\]]*)]\(\s*(<[^>]+>|[^)\s]+)(?:\s+"[^"]*")?\s*\)""")
    private val LINK = Regex("""\[([^\]]+)]\(\s*(<[^>]+>|[^)\s]+)(?:\s+"[^"]*")?\s*\)""")
    private val AUTO = Regex("""&lt;(https?://[^\s&]+(?:&amp;[^\s&]+)*)&gt;""")
    private val BARE = Regex("""(?<![="'>\w])(https?://[^\s<]+[^\s<.,;:!?)\]'"])""")
    private val BOLD = Regex("""(\*\*|__)(?=\S)(.+?)(?<=\S)\1""")
    private val ITALIC = Regex("""(?<![\w*])([*_])(?=\S)(.+?)(?<=\S)\1(?![\w*])""")
    private val STRIKE = Regex("""~~(?=\S)(.+?)(?<=\S)~~""")

    /** Web and mail links, and links within the same place; anything else with a scheme of its own (a script, a file) is not one. */
    private fun safe(url: String): String? {
        val u = url.trim().removePrefix("<").removeSuffix(">").trim()
        if (u.isEmpty()) return null
        val scheme = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):""").find(u)?.groupValues?.get(1)?.lowercase()
        return if (scheme == null || scheme in setOf("http", "https", "mailto")) u else null
    }

    /** One line's words: escaped first, then marked up, code spans left alone. */
    fun inline(text: String): String {
        val codes = mutableListOf<String>()
        var s = CODE.replace(text) { codes += Readable.escape(it.groupValues[1]); "\u0000${codes.size - 1}\u0000" }
        val links = mutableListOf<String>()
        fun keep(html: String): String { links += html; return "\u0001${links.size - 1}\u0001" }
        s = IMAGE.replace(s) { m -> safe(m.groupValues[2])?.let { keep("<img src=\"${Readable.escape(it)}\" alt=\"${Readable.escape(m.groupValues[1])}\">") } ?: Readable.escape(m.value) }
        s = LINK.replace(s) { m -> safe(m.groupValues[2])?.let { keep("<a href=\"${Readable.escape(it)}\">${markup(Readable.escape(m.groupValues[1]))}</a>") } ?: Readable.escape(m.value) }
        s = Readable.escape(s)
        s = AUTO.replace(s) { m -> keep("<a href=\"${m.groupValues[1]}\">${m.groupValues[1]}</a>") }
        s = BARE.replace(s) { m -> keep("<a href=\"${m.groupValues[1]}\">${m.groupValues[1]}</a>") }
        s = markup(s)
        s = Regex("\u0001(\\d+)\u0001").replace(s) { links[it.groupValues[1].toInt()] }
        return Regex("\u0000(\\d+)\u0000").replace(s) { "<code>${codes[it.groupValues[1].toInt()]}</code>" }
    }

    private fun markup(s: String): String = ITALIC.replace(STRIKE.replace(BOLD.replace(s) { "<strong>${it.groupValues[2]}</strong>" }) { "<del>${it.groupValues[1]}</del>" }) { "<em>${it.groupValues[2]}</em>" }
}
