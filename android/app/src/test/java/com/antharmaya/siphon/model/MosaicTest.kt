package com.antharmaya.siphon.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MosaicTest {
    private val usual = listOf(9f / 16, 16f / 9, 3f / 4, 4f / 3, 1f, 9f / 20, 2.35f, 4f / 5)
    private fun phone(n: Int, seed: Int = 1) = Random(seed).let { r -> List(n) { usual[r.nextInt(usual.size)] } }

    @Test fun everyShapeIsKeptAndEveryPictureIsThereOnce() = listOf(2, 3, 4, 5).forEach { across ->
        val shapes = phone(400, across)
        val bands = Mosaic.of(shapes, 1000f, 16f, across)
        assertEquals("in the order they came", shapes.indices.toList(), bands.flatMap { b -> b.tiles.map { it.index } })
        bands.forEach { b -> b.tiles.forEach { t -> assertTrue("$t is ${t.w / t.h}, should be ${shapes[t.index]}", Mosaic.off(t, shapes[t.index]) < .01) } }
    }

    @Test fun nothingOverlapsAndNoHoleIsLeft() = listOf(2, 3, 5).forEach { across ->
        val bands = Mosaic.of(phone(300, 7), 1000f, 0f, across)
        bands.dropLast(1).forEach { b ->
            val covered = b.tiles.sumOf { it.w.toDouble() * it.h }
            assertEquals("the band is full", 1000.0 * b.height, covered, 1000.0 * b.height * .002)
            b.tiles.forEach { t -> assertTrue(t.x >= -.5f && t.x + t.w <= 1000.5f && t.y >= -.5f && t.y + t.h <= b.height + .5f) }
        }
    }

    @Test fun gapsAreTheSameEverywhere() {
        val b = Mosaic.of(phone(60, 3), 1000f, 20f, 3).first { it.tiles.size > 2 }
        val right = b.tiles.maxOf { it.x + it.w }
        assertEquals(1000f, right, .5f)
        b.tiles.forEach { t -> b.tiles.filter { it.x > t.x + t.w - 1 && it.y < t.y + t.h && it.y + it.h > t.y }.minOfOrNull { it.x - t.x - t.w }?.let { assertEquals("between two side by side", 20f, it, .5f) } }
    }

    @Test fun aWallIsNotOnePatternAndNothingIsASliver() {
        val bands = Mosaic.of(phone(200, 5), 1000f, 16f, 3)
        assertTrue("tall and wide make different blocks", bands.map { b -> b.tiles.map { (it.x * 10).toInt() to (it.w * 10).toInt() } }.distinct().size > bands.size / 2)
        val small = bands.flatMap { it.tiles }.count { minOf(it.w, it.h) < 120 }
        assertTrue("$small slivers", small < 6)
    }

    @Test fun aFewAreNotBlownUp() {
        assertTrue("one tall photo doesn't take the screen", Mosaic.of(listOf(.75f), 1000f, 16f, 3).single().height < 900)
        assertEquals(2, Mosaic.of(listOf(.75f, 1.77f), 1000f, 16f, 3).sumOf { it.tiles.size })
        assertTrue(Mosaic.of(emptyList(), 1000f, 16f, 3).isEmpty())
        assertEquals("one across has the whole width", 1000f, Mosaic.of(listOf(1.77f), 1000f, 16f, 1).single().tiles[0].w)
    }

    @Test fun twentyThousandAreLaidOutQuickly() {
        val shapes = phone(20_000, 9)
        Mosaic.of(shapes.take(200), 1000f, 16f, 3)
        val t = System.nanoTime()
        val n = Mosaic.of(shapes, 1000f, 16f, 3).size
        val ms = (System.nanoTime() - t) / 1_000_000
        println("20000 pictures, $n bands, $ms ms")
        assertTrue("$ms ms", ms < 4_000)
    }
}
