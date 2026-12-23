package com.antharmaya.siphon.engine.sites

import com.antharmaya.siphon.model.row
import com.antharmaya.siphon.R
import com.antharmaya.siphon.model.say
import com.antharmaya.siphon.model.sayThings
import com.antharmaya.siphon.model.LinkLook
import com.antharmaya.siphon.model.Option
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl

/** One published version of a project. */
internal class Release(val tag: String, val files: List<Held>)

/** What a code project offers, whoever hosts it: the app for this phone, the whole project, the newest release's files. */
internal fun project(name: String, picture: String?, zip: String, zipName: String, release: Release?, folder: Pair<String, List<Held>>? = null): LinkLook.Offer = LinkLook.Offer(name, picture, buildList {
    release?.files?.let(Apps::forThisPhone)?.let { add(Option(Option.Kind.APP, say(R.string.opt_app), listOfNotNull(it.name, sizeWords(it.size)).row(), it.url, file(it.name, it.size))) }
    folder?.let { (path, held) -> add(Option(Option.Kind.FILES, say(R.string.opt_folder), say(R.string.x_in, sayThings("files", held.size), path), zip, files(path, held))) }
    add(Option(Option.Kind.PROJECT, say(R.string.opt_project), say(R.string.opt_project_line), zip, file(zipName)))
    release?.files?.takeIf { it.isNotEmpty() }?.let { add(Option(Option.Kind.FILES, say(R.string.opt_release), "${release.tag}, " + sayThings("files", it.size, alone = false), zip, files("$name ${release.tag}", it))) }
})

object Apps {
    private val OTHER_CHIP = Regex("""x86|x64|amd64|i[36]86|armeabi|armv7|arm32|riscv|s390|ppc64|loong""", RegexOption.IGNORE_CASE)
    private val THIS_CHIP = Regex("""arm64|aarch64|v8a""", RegexOption.IGNORE_CASE)

    /** The Android app among a release's files that runs on a 64-bit ARM phone. Alpine Linux packages end in .apk too. */
    internal fun forThisPhone(files: List<Held>): Held? {
        val apps = files.filter { it.name.endsWith(".apk", true) && !it.name.contains("linux", true) && !it.name.contains("alpine", true) }
        return apps.firstOrNull { THIS_CHIP.containsMatchIn(it.name) } ?: apps.firstOrNull { it.name.contains("universal", true) } ?: apps.firstOrNull { !OTHER_CHIP.containsMatchIn(it.name) }
    }
}

object GitHub : Site {
    private const val API = "https://api.github.com/repos"
    /** First words of GitHub's own pages, which aren't people. */
    private val PAGES = setOf("about", "apps", "codespaces", "collections", "contact", "customer-stories", "enterprise", "events", "explore", "features", "issues", "join", "login", "marketplace", "new", "notifications", "orgs", "pricing", "pulls", "readme", "search", "security", "settings", "site", "sponsors", "stars", "topics", "trending", "users")

    override fun knows(url: HttpUrl) = url.host in setOf("github.com", "www.github.com", "m.github.com", "gist.github.com")

    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val p = url.parts
        if (url.host == "gist.github.com") return if (p.size >= 2) gist(p, web) else null
        if (p.size < 2 || p[0].lowercase() in PAGES) return null
        val (owner, repo) = p[0] to p[1].removeSuffix(".git")
        val at = "$API/$owner/$repo"
        return when (p.getOrNull(2)) {
            null, "tree", "releases", "tags", "commits", "branches" -> {
                if (p.getOrNull(2) == "releases" && p.getOrNull(3) == "download") return null
                val about = web.text(at).json()
                val name = about["name"].str ?: repo
                val face = about["owner"]["avatar_url"].str
                val branch = p.getOrNull(3).takeIf { p.getOrNull(2) == "tree" }
                val zip = "https://github.com/$owner/$repo/archive/${branch ?: "HEAD"}.zip"
                if (p.getOrNull(2) == "releases" && p.getOrNull(3) in setOf("tag", "latest")) {
                    val tag = p.getOrNull(4)
                    val r = release(web.text(if (tag != null) "$at/releases/tags/${enc(tag)}" else "$at/releases/latest").json())
                    if (r != null) return project(name, face, if (tag != null) "https://github.com/$owner/$repo/archive/refs/tags/${enc(tag)}.zip" else zip, "$repo-${r.tag}.zip", r)
                }
                val path = p.drop(4).joinToString("/")
                val folder = if (branch != null && path.isNotEmpty()) path to folder(at, branch, path, "https://github.com/$owner/$repo/raw/$branch", web) else null
                project(name, face, zip, "$repo-${branch ?: about["default_branch"].str ?: "main"}.zip", release(web.text("$at/releases/latest").json()), folder?.takeIf { it.second.isNotEmpty() })
            }
            "blob", "raw", "blame" -> address(url, web)?.let { a -> web.file(a.url)?.let { LinkLook.File(it.filename, it.mimeType, it.contentLength) } }
            else -> null
        }
    }

    override fun address(url: HttpUrl, web: Web): Address? {
        val p = url.parts
        return if (url.host != "gist.github.com" && p.size > 4 && p[2] in setOf("blob", "raw", "blame")) Address("https://github.com/${p[0]}/${p[1]}/raw/${p.drop(3).joinToString("/", transform = ::enc)}") else null
    }

    private fun folder(at: String, branch: String, path: String, raw: String, web: Web): List<Held> =
        web.text("$at/git/trees/${enc(branch)}?recursive=1").json()["tree"].list
            .filter { it["type"].str == "blob" && it["path"].str.orEmpty().startsWith("$path/") }
            .map { f -> f["path"].str!!.let { Held(it.removePrefix("$path/"), "$raw/${it.split('/').joinToString("/", transform = ::enc)}", f["size"].long) } }

    private fun release(r: JsonElement?): Release? = r["tag_name"].str?.let { tag ->
        Release(tag, r["assets"].list.mapNotNull { a -> Held(a["name"].str ?: return@mapNotNull null, a["browser_download_url"].str ?: return@mapNotNull null, a["size"].long) })
    }

    private fun gist(p: List<String>, web: Web): LinkLook? {
        val g = web.text("https://api.github.com/gists/${p[1]}").json()
        val held = g["files"].obj?.values.orEmpty().mapNotNull { f -> Held(f["filename"].str ?: return@mapNotNull null, f["raw_url"].str ?: return@mapNotNull null, f["size"].long) }
        val zip = "https://gist.github.com/${p[0]}/${p[1]}/archive/HEAD.zip"
        val title = g["description"].str ?: held.firstOrNull()?.name ?: "A gist by ${p[0]}"
        return LinkLook.Offer(title, g["owner"]["avatar_url"].str, listOfNotNull(
            held.singleOrNull()?.let { Option(Option.Kind.FILE, it.name, sizeWords(it.size) ?: say(R.string.opt_file_itself), it.url, file(it.name, it.size)) },
            held.takeIf { it.size > 1 }?.let { Option(Option.Kind.FILES, say(R.string.opt_its_files), say(R.string.x_one_by_one, sayThings("files", it.size)), zip, files(title, it)) },
            Option(Option.Kind.PROJECT, say(R.string.opt_everything), say(R.string.opt_everything_line), zip, file("${p[1]}.zip")),
        ))
    }
}

object GitLab : Site {
    override fun knows(url: HttpUrl) = url.host == "gitlab.com"

    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val path = url.parts.takeWhile { it != "-" }
        if (path.size < 2) return null
        val rest = url.parts.drop(path.size + 1)
        if (rest.firstOrNull() in setOf("blob", "raw")) return address(url, web)?.let { a -> web.file(a.url)?.let { LinkLook.File(it.filename, it.mimeType, it.contentLength) } }
        if (rest.isNotEmpty() && rest[0] !in setOf("tree", "releases", "tags", "branches", "commits")) return null
        val at = "https://gitlab.com/api/v4/projects/${enc(path.joinToString("/"))}"
        val about = web.text(at).json() ?: return null
        val branch = rest.getOrNull(1)?.takeIf { rest[0] == "tree" } ?: about["default_branch"].str ?: "HEAD"
        val repo = path.last()
        val r = web.text("$at/releases?per_page=1").json().list.firstOrNull()
        val release = r["tag_name"].str?.let { tag -> Release(tag, r["assets"]["links"].list.mapNotNull { a -> Held(a["name"].str ?: return@mapNotNull null, a["direct_asset_url"].str ?: a["url"].str ?: return@mapNotNull null) }) }
        val zip = "https://gitlab.com/${path.joinToString("/")}/-/archive/${enc(branch)}/$repo-${branch.replace('/', '-')}.zip"
        return project(about["name"].str ?: repo, about["avatar_url"].str, zip, "$repo-${branch.replace('/', '-')}.zip", release)
    }

    override fun address(url: HttpUrl, web: Web): Address? {
        val p = url.parts
        val i = p.indexOf("-")
        return if (i >= 2 && p.getOrNull(i + 1) in setOf("blob", "raw")) Address("https://gitlab.com/" + (p.take(i + 1) + "raw" + p.drop(i + 2)).joinToString("/", transform = ::enc)) else null
    }
}

/** Codeberg and other homes of the same software. */
object Gitea : Site {
    override fun knows(url: HttpUrl) = url.host in setOf("codeberg.org", "gitea.com")

    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val p = url.parts
        if (p.size < 2) return null
        if (p.getOrNull(2) in setOf("src", "raw") && p.size > 5) return address(url, web)?.let { a -> web.file(a.url)?.let { LinkLook.File(it.filename, it.mimeType, it.contentLength) } }
        if (p.getOrNull(2) !in setOf(null, "src", "releases", "tags", "branches", "commits") || (p.getOrNull(2) == "releases" && p.getOrNull(3) == "download")) return null
        val at = "https://${url.host}/api/v1/repos/${p[0]}/${p[1]}"
        val about = web.text(at).json() ?: return null
        val branch = p.getOrNull(4)?.takeIf { p[2] == "src" && p[3] == "branch" } ?: about["default_branch"].str ?: "main"
        val r = web.text("$at/releases?limit=1").json().list.firstOrNull()
        val release = r["tag_name"].str?.let { tag -> Release(tag, r["assets"].list.mapNotNull { a -> Held(a["name"].str ?: return@mapNotNull null, a["browser_download_url"].str ?: return@mapNotNull null, a["size"].long) }) }
        return project(about["name"].str ?: p[1], about["avatar_url"].str ?: about["owner"]["avatar_url"].str, "https://${url.host}/${p[0]}/${p[1]}/archive/${enc(branch)}.zip", "${p[1]}-$branch.zip", release)
    }

    override fun address(url: HttpUrl, web: Web): Address? {
        val p = url.parts
        return if (p.size > 5 && p[2] in setOf("src", "raw")) Address("https://${url.host}/" + (p.take(2) + "raw" + p.drop(3)).joinToString("/", transform = ::enc)) else null
    }
}

object HuggingFace : Site {
    override fun knows(url: HttpUrl) = url.host == "huggingface.co"
    private val PAGES = setOf("models", "docs", "blog", "papers", "posts", "learn", "join", "login", "pricing", "settings", "collections", "organizations", "tasks", "chat", "new")

    /** "models/owner/name" and what follows it. */
    private fun split(url: HttpUrl): Triple<String, String, List<String>>? {
        val p = url.parts
        val kind = p.firstOrNull()?.takeIf { it == "datasets" || it == "spaces" }
        val rest = if (kind != null) p.drop(1) else p
        if (rest.size < 2 || (kind == null && rest[0] in PAGES)) return null
        return Triple(kind ?: "models", "${rest[0]}/${rest[1]}", rest.drop(2))
    }

    override fun look(url: HttpUrl, web: Web): LinkLook? {
        val (kind, name, rest) = split(url) ?: return null
        if (rest.firstOrNull() == "blob") return address(url, web)?.let { a -> web.file(a.url)?.let { LinkLook.File(it.filename, it.mimeType, it.contentLength) } }
        if (rest.isNotEmpty() && rest[0] != "tree") return null
        val ref = rest.getOrNull(1) ?: "main"
        val path = rest.drop(2).joinToString("/")
        val home = "https://huggingface.co/" + (if (kind == "models") "" else "$kind/") + name
        val held = web.text("https://huggingface.co/api/$kind/$name/tree/${enc(ref)}${if (path.isEmpty()) "" else "/$path"}?recursive=true").json().list
            .filter { it["type"].str == "file" && it["path"].str?.substringAfterLast('/')?.startsWith(".git") == false }
            .map { f -> f["path"].str!!.let { Held(it, "$home/resolve/${enc(ref)}/${it.split('/').joinToString("/", transform = ::enc)}", f["size"].long) } }
        return if (held.isEmpty()) null else files(name, held, held.size >= 1000)
    }

    override fun address(url: HttpUrl, web: Web): Address? {
        val (kind, name, rest) = split(url) ?: return null
        return if (rest.size > 2 && rest[0] == "blob") Address("https://huggingface.co/" + (if (kind == "models") "" else "$kind/") + "$name/resolve/" + rest.drop(1).joinToString("/", transform = ::enc)) else null
    }
}
