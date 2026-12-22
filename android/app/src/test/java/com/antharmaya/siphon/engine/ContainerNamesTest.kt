package com.antharmaya.siphon.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ContainerNamesTest {
    private val mp4 = byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray() + ByteArray(64)
    private val m4a = byteArrayOf(0, 0, 0, 0x18) + "ftypM4A ".toByteArray() + ByteArray(64)
    private val mkv = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + "....matroska".toByteArray() + ByteArray(64)
    private val webm = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + "....webm".toByteArray() + ByteArray(64)
    private val ts = ByteArray(188 * 3).also { for (i in 0 until 3) it[i * 188] = 0x47 }

    private fun file(bytes: ByteArray): File =
        Files.createTempFile("cn", ".bin").toFile().apply { writeBytes(bytes); deleteOnExit() }

    @Test
    fun sniff_tellsContainersApart() {
        assertEquals("mp4", ContainerNames.sniff(mp4))
        assertEquals("m4a", ContainerNames.sniff(m4a))
        assertEquals("mkv", ContainerNames.sniff(mkv))
        assertEquals("webm", ContainerNames.sniff(webm))
        assertEquals("ts", ContainerNames.sniff(ts))
        assertNull(ContainerNames.sniff("<html>".toByteArray()))
    }

    @Test
    fun followBytes_fixesOnlyWrongMediaNames() {
        assertEquals("clip [abc].mp4", ContainerNames.followBytes("clip [abc].mkv", file(mp4))) // HLS section case
        assertEquals("clip.mkv", ContainerNames.followBytes("clip.mp4", file(mkv)))
        assertEquals("clip.webm", ContainerNames.followBytes("clip.mp4", file(webm)))
        assertEquals("clip.ts", ContainerNames.followBytes("clip.mkv", file(ts)))
        assertEquals("song.mp4", ContainerNames.followBytes("song.mp4", file(m4a)))
        assertEquals("podcast.m4a", ContainerNames.followBytes("podcast.m4a", file(mp4))) // isom-brand audio keeps .m4a
        assertEquals("clip.mkv", ContainerNames.followBytes("clip.mkv", file(webm)))
        assertEquals("page.html", ContainerNames.followBytes("page.html", file(mp4)))
        assertEquals("clip.mp4", ContainerNames.followBytes("clip.mp4", file(ByteArray(10))))
        assertEquals("noext", ContainerNames.followBytes("noext", file(mp4)))
    }
}
