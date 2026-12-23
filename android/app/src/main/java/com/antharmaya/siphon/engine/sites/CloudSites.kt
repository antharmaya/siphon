package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayThings
import com.antharmaya.siphon.engine.DirectProbe
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.LinkLooks
import com.antharmaya.siphon.model.Option
import okhttp3.HttpUrl

private fun DirectProbe?.asFile(): LinkLook.File? = this?.takeIf { it.isDirectDownload }?.let { LinkLook.File(it.filename, it.mimeType, it.contentLength) }

/** Google Drive files and folders shared by link, and Docs, Sheets and Slides as real files. */
object GoogleDrive : Site {
    override fun knows(url: HttpUrl) = url.host in setOf("drive.google.com", "docs.google.com", "drive.usercontent.google.com")
    private const val MOST_FOLDERS = 40

    private fun id(url: HttpUrl): String? = url.parts.let { p -> p.getOrNull(p.indexOf("d") + 1).takeIf { "d" in p } } ?: url.queryParameter("id")
    private fun folder(url: HttpUrl): String? = url.parts.let { p -> p.getOrNull(p.indexOf("folders") + 1).takeIf { "folders" in p } } ?: url.queryParameter("id")?.takeIf { url.encodedPath.contains("folderview") }

    override fun look(url: HttpUrl, web: Web): LinkLook? {
        folder(url)?.let { return folderLook(it, web) }
        val id = id(url) ?: return null
        val doc = url.parts.firstOrNull { it in setOf("document", "spreadsheets", "presentation") }
        if (doc != null && "e" !in url.parts) return document(doc, id, web)
        val a = address(url, web) ?: return null
        val f = web.file(a.url) ?: return null
        return f.asFile() ?: LinkLook.Locked
    }

    /** Large files come with a "can't scan this" page first; `confirm` answers it, and its form carries the rest. */
    override fun address(url: HttpUrl, web: Web): Address? {
        if (folder(url) != null || url.parts.any { it in setOf("document", "spreadsheets", "presentation") }) return null
        val id = id(url) ?: return null
        val key = url.queryParameter("resourcekey")?.let { "&resourcekey=$it" }.orEmpty()
        val at = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t$key"
        if (web.file(at)?.isDirectDownload != false) return Address(at)
        val uuid = Regex("""name="uuid"\s+value="([^"]+)"""").find(web.text(at).orEmpty())?.groupValues?.get(1)
        return Address(if (uuid != null) "$at&uuid=$uuid" else at)
    }

    private fun document(kind: String, id: String, web: Web): LinkLook {
        val at = "https://docs.google.com/$kind/d/$id/export"
        fun to(f: String) = if (kind == "presentation") "$at/$f" else "$at?format=$f"
        val pdf = web.file(to("pdf"))?.takeIf { it.isDirectDownload } ?: return LinkLook.Locked
        val name = pdf.filename.removeSuffix(".pdf")
        fun option(what: String, line: String, f: String) = Option(Option.Kind.FILE, what, line, to(f), file("$name.$f"))
        return LinkLook.Offer(name, null, listOf(
            option(say(R.string.opt_pdf), say(R.string.opt_pdf_line), "pdf"),
            when (kind) { "document" -> option(say(R.string.opt_word), say(R.string.opt_word_line), "docx"); "spreadsheets" -> option(say(R.string.opt_excel), say(R.string.opt_excel_line), "xlsx"); else -> option(say(R.string.opt_slides), say(R.string.opt_slides_line), "pptx") },
        ) + if (kind == "spreadsheets") listOf(option(say(R.string.opt_sheet), say(R.string.opt_sheet_line), "csv")) else emptyList())
    }

    private val ENTRY = Regex("""id="entry-([\w-]+)".*?<a href="([^"]+)".*?class="flip-entry-title">([^<]*)<""", RegexOption.DOT_MATCHES_ALL)

    internal fun entries(html: String): List<Triple<String, Boolean, String>> =
        html.split("class=\"flip-entry\"").drop(1).mapNotNull { ENTRY.find(it) }.map { m -> Triple(m.groupValues[1], "/folders/" in m.groupValues[2], LinkLooks.unescapeHtml(m.groupValues[3]).trim()) }

    private fun folderLook(id: String, web: Web): LinkLook? {
        val held = mutableListOf<Held>()
        val open = ArrayDeque(listOf(id to ""))
        var title: String? = null
        var seen = 0
        while (open.isNotEmpty() && seen < MOST_FOLDERS) {
            val (f, path) = open.removeFirst()
            val html = web.text("https://drive.google.com/embeddedfolderview?id=$f#list") ?: if (seen == 0) return LinkLook.Locked else continue
            if (seen++ == 0) title = Regex("<title>([^<]*)</title>").find(html)?.groupValues?.get(1)?.let(LinkLooks::unescapeHtml)?.trim()?.takeIf { it.isNotEmpty() }
            entries(html).forEach { (e, isFolder, name) -> if (isFolder) open += e to "$path$name/" else held += Held(path + name, "https://drive.google.com/file/d/$e/view", thumb = if (Names.picture(name)) "https://drive.google.com/thumbnail?id=$e&sz=w400" else null) }
        }
        return if (held.isEmpty()) null else files(title, held, open.isNotEmpty())
    }
}

/** A shared Dropbox link shows a page; the same link with dl=1 is the file, or the folder as a zip. */
object Dropbox : Site {
    override fun knows(url: HttpUrl) = url.on("dropbox.com") && url.parts.firstOrNull() in setOf("s", "scl", "sh")
    override fun address(url: HttpUrl, web: Web) = Address(url.newBuilder().setQueryParameter("dl", "1").build().toString())
    override fun look(url: HttpUrl, web: Web): LinkLook? = web.file(address(url, web).url)?.let { it.asFile() ?: LinkLook.Locked }
}

object OneDrive : Site {
    override fun knows(url: HttpUrl) = url.host == "1drv.ms" || url.on("onedrive.live.com") || (url.on("sharepoint.com") && url.parts.firstOrNull().orEmpty().startsWith(":"))
    override fun address(url: HttpUrl, web: Web): Address? = url.newBuilder().setQueryParameter("download", "1").build().toString().let { u -> Address(u).takeIf { web.file(u)?.isDirectDownload == true } }
    override fun look(url: HttpUrl, web: Web): LinkLook? = address(url, web)?.let { web.file(it.url).asFile() }
}

object MediaFire : Site {
    private const val API = "https://www.mediafire.com/api/1.5"
    override fun knows(url: HttpUrl) = url.on("mediafire.com") && url.parts.firstOrNull() in setOf("file", "file_premium", "folder", "view", "download")

    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val key = url.parts.getOrNull(1) ?: return null
        if (url.parts[0] == "folder") {
            val about = web.text("$API/folder/get_info.php?folder_key=$key&response_format=json").json()["response"]["folder_info"]
            val held = web.text("$API/folder/get_content.php?folder_key=$key&content_type=files&chunk_size=1000&response_format=json").json()["response"]["folder_content"]["files"].list
                .mapNotNull { f -> Held(f["filename"].str ?: return@mapNotNull null, "https://www.mediafire.com/file/${f["quickkey"].str ?: return@mapNotNull null}", f["size"].long) }
            return if (held.isEmpty()) null else files(about["name"].str, held)
        }
        val f = web.text("$API/file/get_info.php?quick_key=$key&response_format=json").json()["response"]["file_info"]
        return file(f["filename"].str ?: return null, f["size"].long)
    }

    /** The page's button carries the real address, plain or as base64. It works for a while only. */
    override fun address(url: HttpUrl, web: Web): Address? {
        if (url.parts[0] == "folder") return null
        val html = web.text("https://www.mediafire.com/file/${url.parts.getOrNull(1) ?: return null}/file") ?: return null
        val at = Regex("""href="(https?://download[\w.-]*\.mediafire\.com/[^"]+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""data-scrambled-url="([^"]+)"""").find(html)?.groupValues?.get(1)?.let { runCatching { String(java.util.Base64.getDecoder().decode(it)) }.getOrNull() }
        return at?.let { Address(LinkLooks.unescapeHtml(it)) }
    }
}

object Pixeldrain : Site {
    private const val API = "https://pixeldrain.com/api"
    override fun knows(url: HttpUrl) = url.on("pixeldrain.com") && url.parts.size == 2 && url.parts[0] in setOf("u", "l")
    override fun address(url: HttpUrl, web: Web): Address? = if (url.parts[0] == "u") Address("$API/file/${url.parts[1]}?download") else null
    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val (kind, id) = url.parts
        if (kind == "u") return web.text("$API/file/$id/info").json().let { f -> LinkLook.File(f["name"].str ?: return null, f["mime_type"].str ?: "application/octet-stream", f["size"].long) }
        val l = web.text("$API/list/$id").json()
        val held = l["files"].list.mapNotNull { f -> Held(f["name"].str ?: return@mapNotNull null, "https://pixeldrain.com/u/${f["id"].str ?: return@mapNotNull null}", f["size"].long) }
        return if (held.isEmpty()) null else files(l["title"].str, held)
    }
}

/** The Internet Archive: a book as its PDF, or everything an item holds. Films and music are left to yt-dlp, which knows their qualities. */
object Archive : Site {
    override fun knows(url: HttpUrl) = url.on("archive.org") && url.parts.size >= 2 && url.parts[0] == "details"
    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val id = url.parts[1]
        val item = web.text("https://archive.org/metadata/$id").json()
        val about = item["metadata"]
        if (about["mediatype"].str in setOf("movies", "audio", "etree", "collection", null)) return null
        fun at(name: String) = "https://archive.org/download/$id/${name.split('/').joinToString("/", transform = ::enc)}"
        val all = item["files"].list.filter { it["format"].str != "Metadata" && it["name"].str?.startsWith("__ia") == false }
        val title = about["title"].str ?: id
        val face = "https://archive.org/services/img/$id"
        val own = all.filter { it["source"].str == "original" }.mapNotNull { f -> f["name"].str?.let { Held(it, at(it), f["size"].long) } }
        fun first(name: String, line: String, ext: String) = all.filter { it["name"].str.orEmpty().endsWith(".$ext", true) }.maxByOrNull { it["size"].long ?: 0 }
            ?.let { f -> val n = f["name"].str!!; Option(Option.Kind.FILE, name, listOfNotNull(line, sizeWords(f["size"].long)).row(), at(n), file(n, f["size"].long)) }
        val options = listOfNotNull(first(say(R.string.opt_the_pdf), say(R.string.opt_every_page), "pdf"), first(say(R.string.opt_ebook), say(R.string.opt_ebook_line), "epub"), own.takeIf { it.isNotEmpty() }?.let { Option(Option.Kind.FILES, say(R.string.opt_all_files), say(R.string.x_one_by_one, sayThings("files", it.size)), url.toString(), files(title, it)) })
        return when { options.isEmpty() -> null; else -> LinkLook.Offer(title, face, options) }
    }
}
