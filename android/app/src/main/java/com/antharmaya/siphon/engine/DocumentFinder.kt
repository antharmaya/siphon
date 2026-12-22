package com.antharmaya.siphon.engine

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A page with nothing to play that stands for one document (a paper's landing page, a repository
 * record) names its file in standard markup Google Scholar reads: `<meta name="citation_pdf_url">`,
 * or `<link rel="alternate" type="application/pdf">`. Only those declared links are followed, and
 * each must answer as a file. Same rule as the engine's `siphon.resolve.document`.
 */
class DocumentFinder(private val http: OkHttpClient) {

    /** The first declared document that answers as a file, as a direct probe, or null. Never throws. */
    fun discover(pageUrl: String, probe: (String, Map<String, String>) -> DirectProbe?): DirectProbe? {
        val (page, html) = runCatching {
            http.newCall(
                Request.Builder().url(pageUrl).header("User-Agent", EmbedFinder.UA).header("Accept-Language", "en").build(),
            ).execute().use { r ->
                if (!r.isSuccessful || !r.header("Content-Type").orEmpty().lowercase().contains("html")) return null
                r.request.url.toString() to r.body.source().use { src ->
                    src.request(MAX_PAGE)
                    src.buffer.readUtf8(minOf(src.buffer.size, MAX_PAGE))
                }
            }
        }.getOrNull() ?: return null
        for (link in links(page, html).take(3)) {
            val found = runCatching { probe(link, mapOf("Referer" to page)) }.getOrNull()
            if (found != null && found.isDirectDownload) return found
        }
        return null
    }

    companion object {
        private const val MAX_PAGE = 2_000_000L
        private val META = Regex("""<meta\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val LINK = Regex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val ATTR = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        private val DOC_META = setOf("citation_pdf_url", "eprints.document_url", "bepress_citation_pdf_url")

        private fun attrs(tag: String): Map<String, String> =
            ATTR.findAll(tag).associate { m -> m.groupValues[1].lowercase() to m.groupValues[2].ifEmpty { m.groupValues[3] } }

        /** Declared document links on a page, best first, absolute, without repeats. */
        fun links(pageUrl: String, html: String): List<String> {
            val base = pageUrl.toHttpUrlOrNull() ?: return emptyList()
            val found = mutableListOf<String>()
            META.findAll(html).forEach { m ->
                val a = attrs(m.value)
                val key = (a["name"] ?: a["property"]).orEmpty().lowercase()
                val content = a["content"]?.trim().orEmpty()
                if (key in DOC_META && content.isNotEmpty()) base.resolve(content)?.let { found += it.toString() }
            }
            LINK.findAll(html).forEach { m ->
                val a = attrs(m.value)
                val rels = a["rel"].orEmpty().lowercase().split(Regex("\\s+"))
                val href = a["href"]?.trim().orEmpty()
                if ("alternate" in rels && a["type"].orEmpty().lowercase() == "application/pdf" && href.isNotEmpty()) {
                    base.resolve(href)?.let { found += it.toString() }
                }
            }
            return found.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct()
        }
    }
}
