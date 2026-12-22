package com.antharmaya.siphon.engine

import com.antharmaya.siphon.model.Intake
import com.antharmaya.siphon.model.IntakeRules
import com.antharmaya.siphon.model.LinkKind
import com.antharmaya.siphon.model.SiphonFormatters
import java.io.File
import java.net.InetAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone against tests/shared/link_rules.json, which the engine's test_shared_rules.py reads too. */
class SharedRulesTest {
    private val rules = Json.parseToJsonElement(File("../../tests/shared/link_rules.json").readText()).jsonObject
    private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.content

    @Test
    fun whatAResponseIs() {
        rules.getValue("responses").jsonArray.map { it.jsonObject }.forEach { r ->
            val head = r.str("head")!!.toByteArray()
            val disposition = r.str("disposition")
            val type = r.str("type")!!
            val what = if (FileKind.isAttachment(disposition)) null else FileKind.streamOrListing(head)
            val got = when {
                what == "listing" -> "listing"
                what != null -> "stream"
                FileKind.isFile(type, disposition, head) -> "file"
                else -> "page"
            }
            assertEquals(r.str("why"), r.str("is"), got)
            if (got == "file") {
                val name = SiphonFormatters.inferFilename(r.str("url")!!, disposition, type)
                val want = r.str("name")!!
                if (want.startsWith("*")) assertTrue("${r.str("why")}: $name", name.endsWith(want.drop(1))) else assertEquals(r.str("why"), want, name)
            }
        }
    }

    @Test
    fun startOrAsk() {
        rules.getValue("intake").jsonArray.map { it.jsonObject }.forEach { r ->
            val kind = LinkKind.fromId(r.str("kind")) ?: LinkKind.OTHER // a kind nobody knows asks
            val starts = r["kinds"]?.jsonObject.orEmpty().entries.associate { (k, v) -> LinkKind.fromId(k)!! to (v.jsonPrimitive.content == "start") }
            val got = Intake.starts(
                kind, IntakeRules(r.str("always_ask") == "true", starts),
                live = r.str("live") == "true", truncated = r.str("truncated") == "true",
            )
            assertEquals(r.str("why"), r.str("do"), if (got) "start" else "ask")
        }
        val defaults = rules.getValue("defaults").jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(defaults, LinkKind.entries.associate { it.id to if (it.startsByDefault) "start" else "ask" })
    }

    @Test
    fun networkScopes() {
        rules.getValue("network_scopes").jsonObject.forEach { (ip, scope) ->
            assertEquals(ip, scope.jsonPrimitive.int, NetGuard.scope(InetAddress.getByName(ip)))
        }
    }
}
