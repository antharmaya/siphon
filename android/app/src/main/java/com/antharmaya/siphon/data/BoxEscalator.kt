package com.antharmaya.siphon.data

import com.antharmaya.siphon.engine.EscalationRequest
import com.antharmaya.siphon.engine.EscalationResult
import com.antharmaya.siphon.engine.Escalator
import com.antharmaya.siphon.engine.LocalDownloader
import com.antharmaya.siphon.model.CreateJobRequest
import kotlinx.coroutines.CancellationException

/**
 * Default [Escalator]: hands the job to the paired Box through `POST /api/v1/jobs`. Any
 * server that speaks Siphon API v1 works, so pointing the Box URL at a relay (a laptop
 * behind a Cloudflare Tunnel, or a hub Worker) needs no change here.
 */
class BoxEscalator(private val box: BoxClient) : Escalator {
    override suspend fun escalate(request: EscalationRequest): EscalationResult = try {
        val job = box.createJob(
            CreateJobRequest(
                url = request.url,
                preset = request.preset,
                audio = request.audioOnly,
                format = request.format?.takeUnless { it == "direct" || it == LocalDownloader.X_ALL },
                dest = "box",
                tags = listOf("from-phone"),
            ),
        )
        EscalationResult.Accepted(remoteJobId = job.id, where = "Box")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        EscalationResult.Declined(e.message ?: "Box request failed")
    }
}
