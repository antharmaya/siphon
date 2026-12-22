package com.antharmaya.siphon.engine

import com.antharmaya.siphon.engine.sites.PageContents
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Pages saved as a browser left them (first line: the address), in the folder RENDERED names: what would be offered. */
class RenderedPagesTest {
    @Test fun whatEachHolds() {
        val dir = System.getenv("RENDERED").orEmpty().also { assumeTrue(it.isNotEmpty()) }
        File(dir).listFiles().orEmpty().forEach { f ->
            val (url, html) = f.readText().split('\n', limit = 2)
            val t0 = System.nanoTime()
            val c = PageContents.read(url, html)
            println("LIVE rendered: $url ${c.pictures.size} pictures, ${c.files.size} files, ${(System.nanoTime() - t0) / 1_000_000} ms; ${c.pictures.take(2)}")
        }
    }
}
