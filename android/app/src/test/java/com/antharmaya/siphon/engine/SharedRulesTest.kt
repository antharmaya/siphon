package com.antharmaya.siphon.engine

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
    fun networkScopes() {
        rules.getValue("network_scopes").jsonObject.forEach { (ip, scope) ->
            assertEquals(ip, scope.jsonPrimitive.int, NetGuard.scope(InetAddress.getByName(ip)))
        }
    }
}
