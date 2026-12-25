package com.antharmaya.siphon.data

import java.io.File

/**
 * Where the folder below keeps its files and what it knows about them, with nothing of Android in it. Files live in
 * `below/`; the ones deleted wait in `below-bin/` for [BIN_DAYS] days; `below-from/` holds, per file, where it lived
 * before; `below-meta.txt` says which album each file is in, each picture's shape, and when each binned file went.
 */
class BelowStore(private val root: File) {
    val dir: File get() = File(root, "below").apply { mkdirs() }
    val bin: File get() = File(root, "below-bin").apply { mkdirs() }
    val from: File get() = File(root, "below-from").apply { mkdirs() }
    private val metaFile get() = File(root, "below-meta.txt")

    /** A file in the bin: when it went, what it was called, and the album it was in. */
    data class Binned(val at: Long, val was: String, val album: String?)

    class Meta(val albums: MutableMap<String, String> = mutableMapOf(), val shapes: MutableMap<String, Float> = mutableMapOf(), val binned: MutableMap<String, Binned> = mutableMapOf())

    /** One file of the folder, as the screen needs it. */
    data class Shelved(val file: File, val album: String?, val shape: Float?)

    @Synchronized fun meta(): Meta {
        val m = Meta()
        if (!metaFile.isFile) return m
        metaFile.readLines().forEach { l ->
            val p = l.split('\t')
            when (p.getOrNull(0)) {
                "a" -> if (p.size >= 3) m.albums[p[1]] = p[2]
                "s" -> if (p.size >= 3) p[2].toFloatOrNull()?.let { m.shapes[p[1]] = it }
                "b" -> if (p.size >= 4) p[2].toLongOrNull()?.let { m.binned[p[1]] = Binned(it, p[3], p.getOrNull(4)?.ifEmpty { null }) }
            }
        }
        return m
    }

    @Synchronized fun save(m: Meta) {
        val lines = m.albums.map { "a\t${it.key}\t${it.value}" } + m.shapes.map { "s\t${it.key}\t${it.value}" } + m.binned.map { "b\t${it.key}\t${it.value.at}\t${it.value.was}\t${it.value.album.orEmpty()}" }
        val tmp = File(root, "below-meta.tmp")
        tmp.writeText(lines.joinToString("\n"))
        if (!tmp.renameTo(metaFile)) { metaFile.delete(); tmp.renameTo(metaFile) }
    }

    @Synchronized fun change(how: (Meta) -> Unit) { val m = meta(); how(m); save(m) }

    /** Everything in the folder, newest first, with what is known about each. */
    fun files(): List<Shelved> {
        val m = meta()
        return dir.listFiles().orEmpty().filter { it.isFile && it.length() > 0 }.sortedByDescending { it.lastModified() }.map { Shelved(it, m.albums[it.name], m.shapes[it.name]) }
    }

    /** The albums that hold something, in the order of their newest file. */
    fun albums(): List<String> = files().mapNotNull { it.album }.distinct()

    /** What waits in the bin, newest first; anything there longer than [BIN_DAYS] days is gone for good first. */
    fun binned(now: Long = System.currentTimeMillis()): List<Pair<File, Binned>> {
        val m = meta()
        val old = m.binned.filter { now - it.value.at > BIN_DAYS * DAY }.keys
        if (old.isNotEmpty()) { old.forEach { forgetOne(it) }; change { mm -> old.forEach { mm.binned.remove(it) } } }
        val left = meta().binned
        return bin.listFiles().orEmpty().filter { it.isFile }.mapNotNull { f -> left[f.name]?.let { f to it } ?: run { f.delete(); null } }.sortedByDescending { it.second.at }
    }

    private fun forgetOne(name: String) { File(bin, name).delete(); File(from, BIN_NOTE + name).delete() }

    /** Into the bin. Returns how many went. */
    fun toBin(names: Collection<String>, now: Long = System.currentTimeMillis()): Int {
        var n = 0
        change { m ->
            for (name in names) {
                val f = File(dir, name).takeIf { it.isFile && it.parentFile?.canonicalPath == dir.canonicalPath } ?: continue
                val to = unique(bin, name)
                if (!f.renameTo(to)) continue
                File(from, name).takeIf { it.exists() }?.renameTo(File(from, BIN_NOTE + to.name))
                m.binned[to.name] = Binned(now, name, m.albums.remove(name))
                m.shapes.remove(name)
                n++
            }
        }
        return n
    }

    /** Out of the bin, under the name it had where there is room, and back in its album. */
    fun putBack(binNames: Collection<String>): Int {
        var n = 0
        change { m ->
            for (b in binNames) {
                val info = m.binned[b] ?: continue
                val f = File(bin, b).takeIf { it.isFile } ?: continue
                val to = unique(dir, info.was)
                if (!f.renameTo(to)) continue
                to.setLastModified(System.currentTimeMillis())
                File(from, BIN_NOTE + b).takeIf { it.exists() }?.renameTo(File(from, to.name))
                info.album?.let { m.albums[to.name] = it }
                m.binned.remove(b)
                n++
            }
        }
        return n
    }

    /** Gone for good, from the bin only. */
    fun forget(binNames: Collection<String>): Int {
        val there = meta().binned.keys
        val going = binNames.filter { it in there }
        going.forEach(::forgetOne)
        change { m -> going.forEach { m.binned.remove(it) } }
        return going.size
    }

    /** Into [album], or out of any album with null. */
    fun setAlbum(names: Collection<String>, album: String?) {
        val a = album?.let(::cleanAlbum)?.ifEmpty { null }
        change { m -> names.forEach { n -> if (File(dir, n).isFile) { if (a == null) m.albums.remove(n) else m.albums[n] = a } } }
    }

    fun setShapes(shapes: Map<String, Float>) { if (shapes.isNotEmpty()) change { m -> m.shapes.putAll(shapes) } }

    /** A file leaving the folder (back to the Library): nothing of it stays known here. */
    fun forgetFile(name: String) { File(from, name).delete(); change { m -> m.albums.remove(name); m.shapes.remove(name) } }

    /** A free name in [d]: "a.jpg", then "a_1.jpg", "a_2.jpg". */
    fun unique(d: File, name: String): File {
        var f = File(d, name)
        var n = 1
        while (f.exists()) { f = File(d, "${name.substringBeforeLast('.')}_$n" + (name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && '.' in name }?.let { ".$it" } ?: "")); n++ }
        return f
    }

    companion object {
        const val BIN_DAYS = 30
        const val DAY = 24L * 60 * 60 * 1000
        private const val BIN_NOTE = ".bin-"

        /** An album's name as typed, with nothing that would break the list it is kept in. */
        fun cleanAlbum(s: String): String = s.replace(Regex("[\\t\\r\\n]"), " ").trim().take(40)
    }
}
