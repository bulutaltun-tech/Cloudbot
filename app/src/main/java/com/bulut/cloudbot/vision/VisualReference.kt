package com.bulut.cloudbot.vision

import java.security.MessageDigest

/** A stable reference identity; labels are not file paths. */
data class VisualReference(val moduleId: String, val topic: String) {
    init {
        require(moduleId.matches(Regex("[a-z][a-z0-9_]{0,63}")))
        require(topic.isNotBlank() && topic.length <= 160)
    }

    val id: String = MessageDigest.getInstance("SHA-256")
        .digest((moduleId + "\u0000" + topic).toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
}

enum class RecognitionStatus { MATCHED, UNKNOWN, UNAVAILABLE }

data class RecognitionObservation(
    val reference: VisualReference,
    val status: RecognitionStatus,
    val match: VisionMatch?,
    val elapsedMs: Long,
    val failure: VisionFailure?
)

/** One explicitly chosen reference; scores are similarities, not probabilities. */
fun observe(reference: VisualReference, result: VisionResult): RecognitionObservation {
    val match = result.match
    val accepted = result.failure == null && match != null &&
        match.shapeScore.isFinite() && match.hsvScore.isFinite() &&
        match.shapeScore in .90..1.0 && match.hsvScore in .92..1.0 &&
        match.bounds.width > 0 && match.bounds.height > 0 &&
        match.screenX.isFinite() && match.screenY.isFinite()
    return RecognitionObservation(reference,
        when {
            result.failure != null -> RecognitionStatus.UNAVAILABLE
            accepted -> RecognitionStatus.MATCHED
            else -> RecognitionStatus.UNKNOWN
        }, if (accepted) match else null, result.elapsedMs, result.failure)
}
