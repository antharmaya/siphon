package com.antharmaya.siphon.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class DrawablesTest {
    /** Android 10 and older start a relative "m" after a "z" from the wrong place, and the icon breaks. */
    @Test fun everySubPathStartsAtAnAbsolutePlace() {
        val bad = File("src/main/res").walk().filter { it.extension == "xml" && it.parentFile.name.startsWith("drawable") }
            .filter { f -> Regex("pathData=\"([^\"]+)\"").findAll(f.readText()).any { Regex("[zZ]\\s*m").containsMatchIn(it.groupValues[1]) } }.map { it.name }.toList()
        assertEquals(emptyList<String>(), bad)
    }
}
