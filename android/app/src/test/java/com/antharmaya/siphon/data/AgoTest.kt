package com.antharmaya.siphon.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AgoTest {
    private val today = LocalDate.of(2026, 12, 26)
    private fun on(n: Int, d: LocalDate, mime: String = "image/jpeg", folder: String? = null) =
        LibraryItem("content://x/$n", "f$n", mime, 1, d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), "f$n", folder = folder)

    @Test fun theFurthestBackThatHasAnyIsChosen() {
        val monthAgo = on(1, LocalDate.of(2026, 11, 26)); val yearAgo = on(2, LocalDate.of(2025, 12, 24))
        val f = Ago.find(listOf(monthAgo, yearAgo), today)!!
        assertEquals(12, f.months); assertEquals(listOf(yearAgo), f.items)
    }

    @Test fun onlyAroundThisDayAndOnlySiphonsOwn() {
        assertNull(Ago.find(listOf(on(1, LocalDate.of(2026, 11, 20))), today)) // six days off a month ago
        assertNull(Ago.find(listOf(on(1, LocalDate.of(2026, 11, 26), folder = "Camera")), today)) // the phone's own gallery
        assertNull(Ago.find(listOf(on(1, today)), today)) // today is not a while ago
        assertEquals(1, Ago.find(listOf(on(1, LocalDate.of(2026, 11, 29))), today)!!.months)
    }

    @Test fun picturesComeFirstThenTheNearestDay() {
        val pdf = on(1, LocalDate.of(2026, 6, 26), "application/pdf"); val far = on(2, LocalDate.of(2026, 6, 29)); val near = on(3, LocalDate.of(2026, 6, 26))
        assertEquals(listOf(near, far, pdf), Ago.find(listOf(pdf, far, near), today)!!.items)
    }
}
