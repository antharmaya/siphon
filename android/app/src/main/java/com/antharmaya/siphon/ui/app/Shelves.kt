package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.R
import com.antharmaya.siphon.data.LibraryItem
import com.antharmaya.siphon.model.say

/**
 * The kinds a wall can be narrowed to, and the rule every bar of them keeps: it offers only the kinds that are there.
 * A folder of screenshots that also holds two screen recordings offers Photos and Video; one that holds only pictures
 * offers nothing, because there is nothing to choose between. No tab ever leads to an empty wall.
 */
internal val SHELF_ORDER = listOf(LibraryItem.Kind.VIDEO, LibraryItem.Kind.SOUND, LibraryItem.Kind.PHOTO, LibraryItem.Kind.READ, LibraryItem.Kind.FILE)

internal fun shelfName(k: LibraryItem.Kind) = say(when (k) {
    LibraryItem.Kind.VIDEO -> R.string.video
    LibraryItem.Kind.SOUND -> R.string.sound
    LibraryItem.Kind.PHOTO -> R.string.photos
    LibraryItem.Kind.READ -> R.string.reading
    LibraryItem.Kind.FILE -> R.string.files
})

/** The kinds held, in the shelves' order. One look at each thing, and it stops as soon as every kind is found. */
internal fun kindsIn(items: Iterable<LibraryItem>, more: Iterable<LibraryItem.Kind> = emptyList()): List<LibraryItem.Kind> {
    val seen = java.util.EnumSet.noneOf(LibraryItem.Kind::class.java)
    seen.addAll(more)
    for (i in items) { seen.add(i.kind); if (seen.size == SHELF_ORDER.size) break }
    return SHELF_ORDER.filter { it in seen }
}

/** The tabs over a wall: All and each kind held, or none at all when it holds one kind or none. */
internal fun shelvesFor(kinds: List<LibraryItem.Kind>): List<LibraryItem.Kind?> = if (kinds.size > 1) listOf(null) + kinds else listOf(null)
