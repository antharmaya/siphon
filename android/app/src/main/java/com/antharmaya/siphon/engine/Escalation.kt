package com.antharmaya.siphon.engine

/**
 * The hand-off from the phone to something bigger when an on-device job fails.
 *
 * The phone tries first. When it gives up (an extractor the phone can't run, a site that
 * needs tools the phone doesn't have), and the user has turned on "Send to Box when the
 * phone fails" (off by default), the job goes to an [Escalator].
 *
 * The default one (`data/BoxEscalator.kt`) posts to the paired Box's `POST /api/v1/jobs`, so
 * any server that speaks Siphon's API v1 is a valid relay: `siphon serve` on a laptop reached
 * through a Cloudflare Tunnel, or a hub Worker that implements the same endpoint. Switching
 * between them is only a change of Box URL and token in settings.
 */
data class EscalationRequest(
    val url: String,
    val preset: String,
    val audioOnly: Boolean,
    val format: String?,
    val reason: String,
)

sealed interface EscalationResult {
    data class Accepted(val remoteJobId: String, val where: String) : EscalationResult
    data class Declined(val why: String) : EscalationResult
}

fun interface Escalator {
    suspend fun escalate(request: EscalationRequest): EscalationResult
}

object EscalationRules {
    /**
     * Whether a failed local job should be handed on. Pauses and user cancels never are, and
     * neither are failures that the Box would hit too (the link is gone, or it's not a link).
     */
    fun shouldEscalate(enabled: Boolean, boxConfigured: Boolean, error: String?): Boolean {
        if (!enabled || !boxConfigured) return false
        val e = error?.lowercase() ?: return true
        val pointless = listOf("http 404", "http 410", "not a valid url", "unsupported url scheme", "more local network", "copy-protected")
        return pointless.none { it in e }
    }

    fun reasonFrom(error: String?): String =
        (error ?: "phone could not finish").lineSequence().first().take(200)
}
