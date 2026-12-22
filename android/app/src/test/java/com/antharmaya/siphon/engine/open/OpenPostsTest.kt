package com.antharmaya.siphon.engine.open

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone against tests/shared/open_posts.json, which the engine's test_open_posts.py reads too. */
class OpenPostsTest {
    private val cases = Json.parseToJsonElement(File("../../tests/shared/open_posts.json").readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull

    @Test
    fun readsEveryFormat() {
        assertTrue(cases.size > 15)
        cases.forEach { case ->
            val web = case.getValue("web").jsonObject
            val asked = mutableListOf<String>()
            val post = OpenPosts { url, _ ->
                asked += url
                web[url]?.jsonObject?.let { a -> Answer(url, a.str("type")!!, a.getValue("body").let { b: JsonElement -> if (b is JsonPrimitive) b.content else b.toString() }) }
            }.read(case.str("url")!!, case["cap"]?.jsonPrimitive?.int ?: OpenPosts.CAP)
            val why = "${case.str("why")}, asked $asked"
            val want = case.getValue("post")
            if (want is JsonNull) return@forEach assertNull(why, post)
            val w = want.jsonObject
            assertEquals(why, OpenPost(w.str("via")!!, w.str("title"), w.str("author"), w.getValue("pieces").jsonArray.map { it.jsonObject }.map { OpenPiece(it.str("url")!!, it.str("kind")!!, it.str("name")!!, it.str("preview")) }, w.getValue("truncated").jsonPrimitive.boolean), post)
        }
    }

    @Test
    fun noPageCanMakeTheScannerSlow() {
        val start = System.nanoTime()
        listOf("<a ".repeat(300_000), "<script>".repeat(100_000), "<".repeat(1_000_000), "<a x=\"".repeat(200_000), "<!--".repeat(200_000), "<a =".repeat(200_000)).forEach { page ->
            Markup.tags(page, "a", "link").count()
            Markup.words(page)
        }
        val seconds = (System.nanoTime() - start) / 1e9
        assertTrue("$seconds s", seconds < 5)
    }

    @Test
    fun aDocumentNestedTooDeepIsNothing() {
        assertNull(OpenPosts { url, _ -> Answer(url, "application/json", "[".repeat(200_000)) }.read("https://deep.example/"))
    }
}
