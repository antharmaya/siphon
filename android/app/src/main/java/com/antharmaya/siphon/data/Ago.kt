package com.antharmaya.siphon.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * What was kept around this day, a while ago: a year, six months, three or one, the furthest back that has any.
 * Shown quietly in the library, the same all day, never as a notification. Pictures first, then the rest.
 */
object Ago {
    val BACK = listOf(12, 6, 3, 1)

    /** Days either side of the same date that still count as "around this day". */
    const val NEAR = 3

    data class Found(val months: Int, val items: List<LibraryItem>)

    fun find(items: List<LibraryItem>, today: LocalDate): Found? {
        val own = items.filter { it.folder == null }.distinctBy { it.key }
        return BACK.firstNotNullOfOrNull { m ->
            val then = today.minusMonths(m.toLong())
            own.filter { kotlin.math.abs(ChronoUnit.DAYS.between(then, it.day)) <= NEAR }
                .sortedWith(compareByDescending<LibraryItem> { it.kind == LibraryItem.Kind.PHOTO || it.kind == LibraryItem.Kind.VIDEO }.thenBy { kotlin.math.abs(ChronoUnit.DAYS.between(then, it.day)) }.thenByDescending { it.savedAt })
                .takeIf { it.isNotEmpty() }?.let { Found(m, it) }
        }
    }
}
