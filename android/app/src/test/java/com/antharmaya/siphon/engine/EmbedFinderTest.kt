package com.antharmaya.siphon.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class EmbedFinderTest {
    private val page = """<html><head>
        <link rel="alternate" type="application/json+oembed" href="/api/oembed.json?url=https%3A%2F%2Fvideo.example%2F42">
        <meta name="twitter:player" content="https://player.video.example/video/42?h=abc">
        <meta property="og:video:url" content="https://player.video.example/video/42?h=abc&amp;x=1">
        </head></html>"""

    @Test
    fun parsePage_findsTheOfficialPlayerAndOembedLink() {
        val (embeds, oembeds) = EmbedFinder.parsePage("https://video.example/42", page)
        assertEquals(
            listOf("https://player.video.example/video/42?h=abc&x=1", "https://player.video.example/video/42?h=abc"),
            embeds,
        )
        assertEquals(listOf("https://video.example/api/oembed.json?url=https%3A%2F%2Fvideo.example%2F42"), oembeds)
    }

    @Test
    fun registryEndpoints_matchWildcardSchemes() {
        val providers = Json.parseToJsonElement(
            """[{"provider_name":"Vid","endpoints":[{"schemes":["https://vid.example/*","https://*.vid.example/v/*"],
               "url":"https://vid.example/oembed.{format}"}]},
               {"provider_name":"Other","endpoints":[{"schemes":["https://other.example/*"],"url":"https://other.example/o"}]}]""",
        ).jsonArray
        assertEquals(listOf("https://vid.example/oembed.json"), EmbedFinder.registryEndpoints("https://vid.example/123", providers))
        assertEquals(listOf("https://vid.example/oembed.json"), EmbedFinder.registryEndpoints("https://www.vid.example/v/9", providers))
        assertEquals(emptyList<String>(), EmbedFinder.registryEndpoints("https://nope.example/1", providers))
    }

    @Test
    fun discover_followsTheOembedLinkToThePlayer() {
        TestHttpServer(ByteArray(0), contentType = "text/html").use { srv ->
            // A page with only an oEmbed link; the oEmbed answer carries the player iframe.
            srv.handle("/watch") {
                TestHttpServer.Reply(
                    200,
                    """<link rel="alternate" type="application/json+oembed" href="/oembed?url=${srv.base}/watch">""",
                    mapOf("Content-Type" to "text/html"),
                )
            }
            srv.handle("/oembed") {
                TestHttpServer.Reply(
                    200,
                    """{"html":"<iframe src=\"${srv.base}/player/7?app=1\" width=\"640\"></iframe>"}""",
                    mapOf("Content-Type" to "application/json"),
                )
            }
            val finder = EmbedFinder(OkHttpClient(), Files.createTempDirectory("embed").toFile())
            assertEquals(listOf("${srv.base}/player/7?app=1"), finder.discover("${srv.base}/watch"))
        }
    }
}
