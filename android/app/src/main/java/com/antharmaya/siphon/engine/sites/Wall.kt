package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.LinkLook

/**
 * An album page: a wall of small pictures, each leading to a page of its own where the real thing is.
 * assets/page/wall.js finds the cards while the page stands in the browser; this reads what it wrote down.
 */
class Wall(val next: String?, val cards: List<Card>) {
    /** [kind]: "video", "picture", "sound", "file", or null when nothing on the card says. */
    data class Card(val url: String, val name: String, val picture: String?, val size: Long?, val seconds: Double?, val kind: String?)

    /** What the cards are, in one word: one kind by its name, several as "pieces". */
    val noun: String get() = when (cards.map { it.kind }.distinct().singleOrNull()) { "video" -> "videos"; "picture" -> "pictures"; "sound" -> "tracks"; "file" -> "files"; else -> "pieces" }

    fun look(title: String?): LinkLook.Collection = LinkLook.Collection(
        title, null, cards.mapIndexed { i, c -> LinkLook.Entry(i + 1, c.url, c.name.ifEmpty { null }, c.seconds, thumb = c.picture, size = c.size, kind = c.kind ?: "piece") }, next != null, cards.firstNotNullOfOrNull { it.picture }, noun,
    )

    companion object {
        private val SAID = Regex("""<script type="application/json" id="siphon-wall">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

        fun read(html: String): Wall? {
            val j = SAID.find(html)?.groupValues?.get(1).json() ?: return null
            val cards = j["cards"].list.mapNotNull { c ->
                Card(c["url"].str ?: return@mapNotNull null, c["name"].str.orEmpty(), c["picture"].str, c["size"].long?.takeIf { it > 0 }, c["seconds"].long?.takeIf { it > 0 }?.toDouble(), c["kind"].str)
            }
            return if (cards.isEmpty()) null else Wall(j["next"].str, cards)
        }
    }
}
