package com.jim.studentlens.link

/**
 * Everything the glasses and the phone say to each other over a [GlassesLink].
 *
 * Only face templates (128 numbers) and card text travel over the link –
 * never camera images.
 */
sealed interface LinkMessage {

    /** Glasses -> phone: the template of the face the teacher is looking at. */
    class FaceEmbedding(
        val frame: FrameMeta,
        val embedding: FloatArray,
        /** True when sent from the link test screen rather than the live pipeline. */
        val isTest: Boolean = false,
    ) : LinkMessage

    /** Phone -> glasses: show this student. [frameId] echoes the embedding it answers. */
    data class Card(val frameId: Long, val name: String, val group: String, val year: Int) : LinkMessage

    /** Phone -> glasses: show nothing (no confident match). [reason] is for debugging only. */
    data class NoMatch(val frameId: Long, val reason: String) : LinkMessage

    /** Either direction: heartbeat and link-test text. Always answered with a [Pong] with the same [id]. */
    data class Ping(val id: Long, val text: String) : LinkMessage

    data class Pong(val id: Long, val text: String) : LinkMessage
}

/** Facts about the camera frame an embedding was computed from (for logs and timing). */
data class FrameMeta(
    /** Increasing number, so a reply can be matched to its request. */
    val frameId: Long,
    val width: Int,
    val height: Int,
    /** Face box in frame pixels: left, top, right, bottom. */
    val faceBox: List<Int>,
    val yawDegrees: Float?,
    val pitchDegrees: Float?,
    val detectionMs: Long,
    val embeddingMs: Long,
)
