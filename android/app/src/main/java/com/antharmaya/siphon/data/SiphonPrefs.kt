package com.antharmaya.siphon.data

import com.antharmaya.siphon.model.Choices
import android.content.Context
import androidx.core.content.edit
import com.antharmaya.siphon.model.LocalEngineMode
import com.antharmaya.siphon.model.LocalJobRecord
import com.antharmaya.siphon.model.RunMode
import com.antharmaya.siphon.model.SiphonPreset
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.time.Instant

/** Where the choices of [SiphonPrefs.sharedChoices] are kept. */
private val SHARED_KEYS = setOf("quality", "default_audio_only", "default_sponsorblock", "subtitles", "folders", "names", "look_accent", "look_corners")

class SiphonPrefs(private val context: Context) {
    private val prefs = context.getSharedPreferences("siphon_prefs", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val jobsFile: File get() = File(context.filesDir, "local_jobs.json")
    private val provenanceFile: File get() = File(context.filesDir, "siphon.jsonl")

    var boxUrl: String
        get() = prefs.getString("box_url", "") ?: ""
        set(value) = prefs.edit { putString("box_url", normalizeUrl(value)) }

    var boxToken: String
        get() = prefs.getString("box_token", "") ?: ""
        set(value) = prefs.edit { putString("box_token", value.trim()) }

    var boxCookie: String
        get() = prefs.getString("box_cookie", "") ?: ""
        set(value) = prefs.edit { putString("box_cookie", value.trim()) }

    var lastBoxEventId: String?
        get() = prefs.getString("last_box_event_id", null)
        set(value) = prefs.edit { putString("last_box_event_id", value) }

    var defaultPreset: SiphonPreset
        // "Best" was the only default until 0.5.7; it could bring films a phone can't play. It's kept once chosen again.
        get() = prefs.getString("quality", null)?.let(SiphonPreset::fromId) ?: prefs.getString("default_preset", null)?.takeIf { it != "best" }?.let(SiphonPreset::fromId) ?: SiphonPreset.FIT
        set(value) = prefs.edit { putString("quality", value.id) }

    var defaultDestination: String
        get() = prefs.getString("default_destination", "device") ?: "device"
        set(value) = prefs.edit { putString("default_destination", value) }

    var defaultAudioOnly: Boolean
        get() = prefs.getBoolean("default_audio_only", false)
        set(value) = prefs.edit { putBoolean("default_audio_only", value) }

    var defaultReviewFirst: Boolean
        get() = prefs.getBoolean("default_review_first", false)
        set(value) = prefs.edit { putBoolean("default_review_first", value) }

    var defaultSponsorBlock: Boolean
        get() = prefs.getBoolean("default_sponsorblock", false)
        set(value) = prefs.edit { putBoolean("default_sponsorblock", value) }

    /** Links sent from the hub's page to the person's phone are fetched by this one. */
    var takesSentLinks: Boolean
        get() = prefs.getBoolean("takes_sent_links", true)
        set(value) = prefs.edit { putBoolean("takes_sent_links", value) }

    var autoPullFromBox: Boolean
        get() = prefs.getBoolean("auto_pull_from_box", false)
        set(value) = prefs.edit { putBoolean("auto_pull_from_box", value) }

    var defaultEngineMode: LocalEngineMode
        get() = LocalEngineMode.entries.firstOrNull {
            it.id == prefs.getString("default_engine_mode", "auto")
        } ?: LocalEngineMode.AUTO
        set(value) = prefs.edit { putString("default_engine_mode", value.id) }

    /** How the person runs Siphon, from the first-run question; null until they answer it. */
    var runMode: RunMode?
        get() = RunMode.fromId(prefs.getString("run_mode", null))
        set(value) = prefs.edit { putString("run_mode", value?.id) }

    /** The choices that follow the person to their other devices (see [com.antharmaya.siphon.model.InStep]), by their shared names. */
    fun sharedChoices(): Map<String, JsonPrimitive> = choices.let { c ->
        mapOf(
            "quality" to JsonPrimitive(defaultPreset.id), "sound" to JsonPrimitive(defaultAudioOnly), "sponsors" to JsonPrimitive(defaultSponsorBlock), "subtitles" to JsonPrimitive(c.subtitles),
            "sort" to JsonPrimitive(c.folders.id), "names" to JsonPrimitive(c.names.id), "accent" to JsonPrimitive(lookAccent), "corners" to JsonPrimitive(lookCorners),
        )
    }

    /** Takes a choice made elsewhere. One this phone doesn't know is left alone. */
    fun follow(name: String, v: JsonPrimitive) {
        val s = v.contentOrNull ?: return
        when (name) {
            // "Best" elsewhere means the best this phone does.
            "quality" -> SiphonPreset.entries.firstOrNull { it.id == s }?.let { defaultPreset = if (it == SiphonPreset.BEST) SiphonPreset.FIT else it }
            "sound" -> v.booleanOrNull?.let { defaultAudioOnly = it }
            "sponsors" -> v.booleanOrNull?.let { defaultSponsorBlock = it }
            "subtitles" -> v.booleanOrNull?.let { choices = choices.copy(subtitles = it) }
            "sort" -> Choices.Folders.entries.firstOrNull { it.id == s }?.let { choices = choices.copy(folders = it) }
            "names" -> Choices.Names.entries.firstOrNull { it.id == s }?.let { choices = choices.copy(names = it) }
            "accent" -> if (s in setOf("lime", "mint", "sky", "peach", "violet")) lookAccent = s
            "corners" -> if (s in setOf("round", "soft", "square")) lookCorners = s
        }
    }

    /** When the newest closing was that Siphon has already spoken of (epoch ms). */
    var closedTold: Long
        get() = prefs.getLong("closed_told", 0)
        set(value) = prefs.edit { putLong("closed_told", value) }

    /** Whether the person has said how downloads are kept: asked once, on the first open. */
    var whereAnswered: Boolean
        get() = prefs.getBoolean("asked_where", false) || choices.folders != Choices.Folders.ONE
        set(value) = prefs.edit { putBoolean("asked_where", value) }

    var sharedKnown: Map<String, com.antharmaya.siphon.model.Shared>
        get() = runCatching { Json.decodeFromString<Map<String, com.antharmaya.siphon.model.Shared>>(prefs.getString("shared_known", null) ?: "{}") }.getOrDefault(emptyMap())
        set(value) = prefs.edit { putString("shared_known", Json.encodeToString(value)) }

    /** Called when a shared choice changes. Keep what this returns, or Android forgets the listener. */
    fun onSharedChange(then: () -> Unit) = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k in SHARED_KEYS) then() }.also(prefs::registerOnSharedPreferenceChangeListener)

    // How the app looks and moves ("Make it yours"); see ui/theme/LookPrefs.
    var lookAccent: String
        get() = prefs.getString("look_accent", "lime") ?: "lime"
        set(value) = prefs.edit { putString("look_accent", value) }
    var lookHome: String
        get() = prefs.getString("look_home", "pictures") ?: "pictures"
        set(value) = prefs.edit { putString("look_home", value) }
    var lookCorners: String
        get() = prefs.getString("look_corners", "round") ?: "round"
        set(value) = prefs.edit { putString("look_corners", value) }
    var lookMotion: String
        get() = prefs.getString("look_motion", "full") ?: "full"
        set(value) = prefs.edit { putString("look_motion", value) }
    var choices: Choices
        get() = Choices(
            prefs.getInt("at_once", 3).coerceIn(1, Choices.MOST_AT_ONCE), prefs.getInt("limit_kb", 0).coerceAtLeast(0), prefs.getBoolean("wifi_only", false),
            Choices.Folders.entries.firstOrNull { it.id == prefs.getString("folders", null) } ?: Choices.Folders.ONE,
            Choices.Names.entries.firstOrNull { it.id == prefs.getString("names", null) } ?: Choices.Names.TITLE, prefs.getBoolean("subtitles", false),
        )
        set(v) = prefs.edit {
            putInt("at_once", v.atOnce); putInt("limit_kb", v.limitKb); putBoolean("wifi_only", v.wifiOnly)
            putString("folders", v.folders.id); putString("names", v.names.id); putBoolean("subtitles", v.subtitles)
        }

    var lookHand: String
        get() = prefs.getString("look_hand", "right") ?: "right"
        set(value) = prefs.edit { putString("look_hand", value) }

    var lookBeside: String
        get() = prefs.getString("look_beside", "library") ?: "library"
        set(value) = prefs.edit { putString("look_beside", value) }

    var libraryColumns: Int
        get() = prefs.getInt("library_columns", 3)
        set(value) = prefs.edit { putInt("library_columns", value.coerceIn(2, 5)) }

    /** The phone's own videos and photos in the library. Off until someone wants it: Siphon is for downloads first. */
    /** Someone said "Not now" to the phone's gallery in the library; it stays in Settings. */
    /** The picture that opens the folder below, by name and size; null while there is none. */
    var belowKey: String?
        get() = prefs.getString("below_key", null)
        set(value) = prefs.edit { if (value == null) remove("below_key") else putString("below_key", value) }

    /** When "Make room" was last answered, and how much room was left then: it comes back after three days, or once that halves. */
    var roomSaidAt: Long
        get() = prefs.getLong("room_said_at", 0)
        set(value) = prefs.edit { putLong("room_said_at", value) }
    var roomFreeThen: Long
        get() = prefs.getLong("room_free_then", 0)
        set(value) = prefs.edit { putLong("room_free_then", value) }

    var galleryDeclined: Boolean
        get() = prefs.getBoolean("gallery_declined", false)
        set(value) = prefs.edit { putBoolean("gallery_declined", value) }
    var phoneGallery: Boolean
        get() = prefs.getBoolean("phone_gallery", false)
        set(value) = prefs.edit { putBoolean("phone_gallery", value) }

    /** The first download that ever finished gets the big moment, once. */
    var celebratedFirst: Boolean
        get() = prefs.getBoolean("celebrated_first", false)
        set(value) = prefs.edit { putBoolean("celebrated_first", value) }

    var ytDlpVersion: String
        get() = prefs.getString("yt_dlp_version", "") ?: ""
        set(value) = prefs.edit { putString("yt_dlp_version", value) }

    val hasBoxConfig: Boolean
        get() = boxUrl.isNotBlank() && (boxToken.isNotBlank() || boxCookie.isNotBlank())

    /** Send the user's own in-app browser sign-in (cookies for that site) with downloads. Off by default. */
    var useInAppSignIn: Boolean
        get() = prefs.getBoolean("use_in_app_sign_in", false)
        set(value) = prefs.edit { putBoolean("use_in_app_sign_in", value) }

    /** Hand a failed on-device job to the paired Box (or any /api/v1 relay). Off by default. */
    var sendToBoxOnFailure: Boolean
        get() = prefs.getBoolean("send_to_box_on_failure", false)
        set(value) = prefs.edit { putBoolean("send_to_box_on_failure", value) }

    /** Copy each finished on-device download to the hub's R2 vault. Off by default. */
    var lookPace: String
        get() = prefs.getString("look_pace", "wheel") ?: "wheel"
        set(value) = prefs.edit { putString("look_pace", value) }

    /** Keep ads and trackers out of the in-app browser. */
    /** A shared link is taken at once, with no sheet. */
    var shareStraight: Boolean
        get() = prefs.getBoolean("share_straight", false)
        set(value) = prefs.edit { putBoolean("share_straight", value) }

    /** The phone cut a download off while Siphon was closed: 1 not yet said, 2 asked about. */
    var phoneStops: Int
        get() = prefs.getInt("phone_stops", 0)
        set(value) = prefs.edit { putInt("phone_stops", value) }

    var askedForNotices: Boolean
        get() = prefs.getBoolean("asked_notices", false)
        set(value) = prefs.edit { putBoolean("asked_notices", value) }

    var blockAds: Boolean
        get() = prefs.getBoolean("block_ads", true)
        set(value) = prefs.edit { putBoolean("block_ads", value) }

    /** Sites whose desktop page was asked for; they open that way from then on. */
    var deskSites: Set<String>
        get() = prefs.getStringSet("desk_sites", null).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("desk_sites", value) }

    /** Places of the person's own that this phone sends to by itself. Their passwords are stored locked. */
    var ownPlaces: List<com.antharmaya.siphon.send.OwnPlace>
        get() = runCatching { json.decodeFromString<List<com.antharmaya.siphon.send.OwnPlace>>(prefs.getString("own_places", null) ?: "[]") }.getOrDefault(emptyList())
        set(value) = prefs.edit { putString("own_places", json.encodeToString(value)) }

    var backupToVault: Boolean
        get() = prefs.getBoolean("backup_to_vault", false)
        set(value) = prefs.edit { putBoolean("backup_to_vault", value) }

    /** Auth headers for the paired Box or hub (Bearer token, or session cookie + X-Siphon). */
    fun boxAuthHeaders(isMutation: Boolean = true): Map<String, String> = when {
        boxToken.isNotBlank() -> mapOf("Authorization" to "Bearer $boxToken")
        boxCookie.isNotBlank() -> buildMap {
            put("Cookie", "siphon=$boxCookie")
            if (isMutation) put("X-Siphon", "1")
        }
        else -> emptyMap()
    }

    var ytDlpLastUpdateOkMs: Long
        get() = prefs.getLong("yt_dlp_last_update_ok_ms", 0L)
        set(value) = prefs.edit { putLong("yt_dlp_last_update_ok_ms", value) }

    var ytDlpLastUpdateAttemptMs: Long
        get() = prefs.getLong("yt_dlp_last_update_attempt_ms", 0L)
        set(value) = prefs.edit { putLong("yt_dlp_last_update_attempt_ms", value) }

    var ytDlpLastUpdateFailed: Boolean
        get() = prefs.getBoolean("yt_dlp_last_update_failed", false)
        set(value) = prefs.edit { putBoolean("yt_dlp_last_update_failed", value) }

    fun clearBoxAuth() {
        prefs.edit {
            remove("box_token")
            remove("box_cookie")
            remove("last_box_event_id")
        }
    }

    @Synchronized
    fun loadLocalJobs(): List<LocalJobRecord> {
        if (!jobsFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<LocalJobRecord>>(jobsFile.readText())
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveLocalJobs(jobs: List<LocalJobRecord>) {
        val tmp = File(context.filesDir, "local_jobs.json.tmp")
        tmp.writeText(json.encodeToString(jobs))
        tmp.renameTo(jobsFile)
    }

    @Serializable
    private data class ProvenanceEntry(
        val ts: String,
        val id: String,
        val url: String,
        val origin: String,
        val title: String?,
        val source: String?,
        val files: List<String>,
        val size: Long?,
    )

    @Synchronized
    fun appendProvenance(
        id: String,
        url: String,
        origin: String,
        title: String?,
        source: String?,
        files: List<String>,
        size: Long?,
    ) {
        val entry = ProvenanceEntry(
            ts = Instant.now().toString(),
            id = id,
            url = url,
            origin = origin,
            title = title,
            source = source,
            files = files,
            size = size,
        )
        provenanceFile.appendText(json.encodeToString(entry) + "\n")
    }

    /** File name → link, from everything this phone ever saved. */
    @Synchronized
    fun savedFrom(): Map<String, String> = runCatching {
        provenanceFile.readLines().mapNotNull { l -> runCatching { json.decodeFromString<ProvenanceEntry>(l) }.getOrNull() }
            .flatMap { e -> e.files.map { it.substringAfterLast('/') to e.url } }.toMap()
    }.getOrDefault(emptyMap())

    fun readProvenanceTail(maxLines: Int = 50): List<String> {
        if (!provenanceFile.exists()) return emptyList()
        return provenanceFile.readLines().takeLast(maxLines).reversed()
    }

    companion object {
        /** The shared choices as they are before anyone touches them. */
        val UNTOUCHED: Map<String, JsonPrimitive> = mapOf(
            "quality" to JsonPrimitive("fit"), "sound" to JsonPrimitive(false), "sponsors" to JsonPrimitive(false), "subtitles" to JsonPrimitive(false),
            "sort" to JsonPrimitive("one"), "names" to JsonPrimitive("title"), "accent" to JsonPrimitive("lime"), "corners" to JsonPrimitive("round"),
        )
        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
        }
    }
}
