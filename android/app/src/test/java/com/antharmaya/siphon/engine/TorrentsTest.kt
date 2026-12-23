package com.antharmaya.siphon.engine

import android.app.Application
import android.os.IBinder
import com.antharmaya.siphon.model.Inside
import com.antharmaya.siphon.model.Insides
import com.antharmaya.siphon.model.JobProgress
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.concurrent.thread

/** The app's side of torrents, with the other process played by the test: it can go down whenever the test says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TorrentsTest {
    private val magnet = "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c"
    private val dir = Files.createTempDirectory("t").toFile()

    /** One life of the other process. [plays] is what it does with a download. */
    private inner class Life(val plays: Life.(String, ITorrentsSay) -> Unit) : ITorrents.Stub() {
        val heard = mutableListOf<String>()
        private val waiting = mutableListOf<IBinder.DeathRecipient>()
        fun die() { synchronized(waiting) { waiting.toList() }.forEach { it.binderDied() } }
        override fun linkToDeath(r: IBinder.DeathRecipient, flags: Int) { synchronized(waiting) { waiting += r } }
        override fun unlinkToDeath(r: IBinder.DeathRecipient, flags: Int): Boolean = synchronized(waiting) { waiting.remove(r) }
        override fun look(id: String, magnet: String, say: ITorrentsSay) { thread { plays(id, say) } }
        override fun download(id: String, magnet: String, chosen: IntArray, dir: String, limitKb: Int, say: ITorrentsSay) { heard += "download ${chosen.toList()} $limitKb"; thread { plays(id, say) } }
        override fun stop(id: String) { heard += "stop" }
        override fun limit(id: String, kb: Int) { heard += "limit $kb" }
        override fun watch(id: String, on: Boolean) { heard += "watch $on" }
        override fun inOrder(id: String, on: Boolean) { heard += "inOrder $on" }
        override fun limits(id: String, downKb: Int, upKb: Int) { heard += "limits $downKb $upKb" }
        override fun morePeople(id: String) { heard += "more" }
        override fun turn(id: String, file: Int, turn: String) { heard += "turn $file $turn" }
        override fun reach(id: String, file: Int, at: Long): Long { heard += "reach $file $at"; return 7 }
    }

    private var opened = 0
    private fun torrents(vararg lives: Life) = Torrents(object : Torrents.Door {
        override fun open(): ITorrents = lives[minOf(opened, lives.lastIndex)].also { opened++ }
        override fun close() {}
    }, File(dir, "kept"))

    private fun Torrents.get(log: MutableList<String> = mutableListOf(), progress: MutableList<Double?> = mutableListOf(), limit: () -> Int = { 0 }, stop: () -> Boolean = { false }) =
        download(magnet, listOf(1, 3), dir, limit, "job", { progress += it.percent }, { log += it }, stop)

    @Test fun whenTheOtherProcessGoesDownTheTorrentGoesOn() {
        val falls = Life { _, say -> say.progress(Parcels.json.encodeToString(JobProgress.serializer(), JobProgress(percent = 40.0))); Thread.sleep(100); die() }
        val works = Life { _, say -> say.ended("done", "=/a/one.mp4\n/a/two.mp4") }
        val log = mutableListOf<String>(); val progress = mutableListOf<Double?>()
        assertEquals(listOf("one.mp4", "two.mp4"), torrents(falls, works).get(log, progress).map { it.name })
        assertEquals(listOf<Double?>(40.0), progress)
        assertEquals("said once", 1, log.count { "starts again" in it })
        assertEquals("the same files are asked for", "download [1, 3] 0", works.heard.first())
    }

    @Test fun oneThatAlwaysTakesItDownIsLeft() {
        val falls = Life { _, _ -> Thread.sleep(20); die() }
        val e = assertThrows(IOException::class.java) { torrents(falls).get() }
        assertTrue(e.message!!, "keeps stopping" in e.message!!)
        assertEquals(4, opened)
    }

    @Test fun whatWentWrongAndAPauseAreToldAsBefore() {
        assertEquals("Nobody is sharing this", assertThrows(IOException::class.java) { torrents(Life { _, say -> say.ended("failed", "=Nobody is sharing this") }).get() }.message)
        opened = 0
        var stop = false
        val life = Life { _, say -> stop = true; while ("stop" !in heard) Thread.sleep(20); say.ended("stopped", "=") }
        assertThrows(InterruptedException::class.java) { torrents(life).get(stop = { stop }) }
        assertEquals("told once", 1, life.heard.count { it == "stop" })
    }

    @Test fun itsInsideIsSeenAndSteeredFromHere() {
        var kb = 0
        val life = Life { id, say ->
            say.ready()
            while ("watch true" !in heard) Thread.sleep(20)
            val big = Inside(says = "x".repeat(150_000), files = emptyList())
            say.inside(Parcels.pack(Parcels.json.encodeToString(Inside.serializer(), big), File(dir, "between"), id), 77)
            assertEquals(150_000, Insides.all.value["job"]!!.says.length)
            assertEquals(listOf(77L), Insides.all.value["job"]!!.rates)
            Insides.reins("job")!!.run { inOrder(true); limits(5, 6); morePeople(); turn(2, Turn.FIRST); assertEquals(7L, reach(2, 99)) }
            kb = 300
            while ("limit 300" !in heard) Thread.sleep(20)
            say.ended("done", "=/a/one.mp4")
        }
        Insides.watch("job")
        try { torrents(life).get(limit = { kb }) } finally { Insides.leave("job") }
        assertTrue(life.heard.toString(), life.heard.containsAll(listOf("inOrder true", "limits 5 6", "more", "turn 2 FIRST", "reach 2 99")))
        assertEquals("nothing is left behind", null, Insides.all.value["job"])
    }

    @Test fun theListOfFilesComesAcross() {
        val list = Listing("Films", listOf(Listing.Named(1, "a.mp4", 5), Listing.Named(3, "b.srt", null)), magnet)
        val falls = Life { _, _ -> die() }
        val works = Life { _, say -> say.ended("done", "=" + Parcels.json.encodeToString(Listing.serializer(), list)) }
        val look = torrents(falls, works).look(magnet) as LinkLook.Collection
        assertEquals(listOf("$magnet#1", "$magnet#3"), look.entries.map { it.url })
        assertEquals("Films" to magnet, look.title to look.link)
        assertEquals(LinkLook.Unknown, torrents(Life { _, say -> say.ended("done", "=") }).look(magnet))
        assertNotNull(look.entries[0].size)
    }
}
