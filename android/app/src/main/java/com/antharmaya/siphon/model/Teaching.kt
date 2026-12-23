package com.antharmaya.siphon.model

import com.antharmaya.siphon.R

/**
 * How someone runs Siphon, asked once on first open. Phone only needs nothing else; the rest
 * add another machine for big jobs, paired from Settings. Any of them can change later.
 */
enum class RunMode(val id: String, private val what: Int, private val how: Int?) {
    PHONE("phone", R.string.run_phone, null),
    HOME("home", R.string.run_home, R.string.run_home_how),
    COMPUTER("computer", R.string.run_computer, R.string.run_computer_how),
    SERVER("server", R.string.run_server, R.string.run_server_how),
    CLOUD("cloud", R.string.run_cloud, R.string.run_cloud_how),
    ;

    val line get() = say(what)
    val setupHint get() = how?.let { say(it) }
    val needsPairing: Boolean get() = how != null

    companion object {
        fun fromId(id: String?): RunMode? = entries.firstOrNull { it.id == id }
    }
}

/** One plain sentence per setting: what happens when it's on, shown right under the control. */
object SettingHelp {
    val REVIEW_FIRST get() = say(R.string.help_review)
    val SPONSORBLOCK get() = say(R.string.help_sponsors)
    val RESOLVER get() = say(R.string.help_resolver)
    val SIGN_IN get() = say(R.string.help_sign_in)
    val HAND_OFF get() = say(R.string.help_hand_off)
    val VAULT get() = say(R.string.help_vault)
    val SENT_LINKS get() = say(R.string.help_sent)
    val AUTO_PULL get() = say(R.string.help_pull)
    val CLEAR_LIST get() = say(R.string.help_clear)

    /** Every sentence, for tests that keep them short and plain. */
    val all: List<String>
        get() = listOf(REVIEW_FIRST, SPONSORBLOCK, RESOLVER, SIGN_IN, HAND_OFF, VAULT, AUTO_PULL, SENT_LINKS, CLEAR_LIST) + SiphonPreset.entries.flatMap { p -> listOf(Phone(), Phone(2160, plays4k = true), Phone(1080, plays4k = true)).flatMap { listOf(Quality.good(p, it), Quality.cost(p, it)) } } + RunMode.entries.flatMap { listOfNotNull(it.line, it.setupHint) }
}
