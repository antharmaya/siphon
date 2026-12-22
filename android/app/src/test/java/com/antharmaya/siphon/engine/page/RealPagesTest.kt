package com.antharmaya.siphon.engine.page

import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Recordings of real players (one folder each, in the folder RECORDED names), put together as the app would. */
class RealPagesTest {
    @Test fun eachBecomesOneFile() {
        val dir = System.getenv("RECORDED").orEmpty().also { assumeTrue(it.isNotEmpty()) }
        File(dir).listFiles { f -> f.isDirectory }.orEmpty().forEach { d ->
            val p = PageJoin.plan(d)
            val code = ProcessBuilder(listOf("ffmpeg") + p.args).redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor() }
            println("LIVE recorded: ${d.name} ${p.out.name} ${p.seconds}s of ${p.length}s, missing ${p.missing}, whole ${p.complete}, ffmpeg $code, ${p.out.length()} bytes")
        }
    }
}
