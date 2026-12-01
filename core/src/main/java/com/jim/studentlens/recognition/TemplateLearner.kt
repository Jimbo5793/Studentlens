package com.jim.studentlens.recognition

import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.students.FaceTemplate
import com.jim.studentlens.students.Student

/**
 * Makes recognition improve with use: when a student is recognised with high
 * certainty, the template of the live face is kept as an extra "LEARNED"
 * template, so later views (other angles, lighting, glasses camera) match
 * better. Like enrolment, only the 128 numbers are kept – never an image.
 *
 * A wrong template would make the app confuse two people for good, so a face is
 * only learned when ALL of these hold:
 *  1. this frame's match confirmed the student (not merely followed by NameTracker)
 *  2. score >= learnMinScore and margin >= learnMinMargin   (very sure)
 *  3. similarity to the student's ENROLLED templates >= learnAnchorMinScore
 *     (learned templates alone can't vouch for a face, so errors can't snowball)
 *  4. face big and sharp enough (the enrolment quality limits)
 *  5. similarity to every existing template < learnMaxSimilarity
 *     (it must add a new view, not repeat one)
 *  6. at least learnIntervalMs since this student last learned
 * At most learnMaxTemplates learned templates per student; when full, the
 * oldest is replaced, so the app follows changes such as a new haircut.
 *
 * Only templates of [modelId] (the running model) are compared or added.
 *
 * Not thread-safe: use from the pipeline's frame thread only.
 */
class TemplateLearner(private val config: RecognitionConfig, private val modelId: String) {

    private val lastLearnedMs = mutableMapOf<String, Long>()

    /**
     * Returns [student] with the new template added, or null if this face should
     * not be learned. [nowMs] is SystemClock.elapsedRealtime().
     */
    fun consider(
        student: Student,
        decision: IdentityDecider.Decision,
        template: FloatArray,
        frame: CameraFrame,
        face: FaceResult,
        nowMs: Long,
    ): Student? {
        if (decision.student?.id != student.id || decision.best?.student?.id != student.id) return null
        val score = decision.best?.score ?: return null
        val margin = decision.margin ?: return null
        if (score < config.learnMinScore || margin < config.learnMinMargin) return null

        val last = lastLearnedMs[student.id]
        if (last != null && nowMs - last < config.learnIntervalMs) return null

        val enrolled = student.templates.filter { it.pose != LEARNED }
        val anchor = enrolled.filter { it.model == modelId }
            .maxOfOrNull { cosineSimilarity(template, it.embedding) } ?: return null
        if (anchor < config.learnAnchorMinScore) return null

        if (face.box.width() < config.minFaceSizePx) return null
        if (FaceQuality.sharpness(frame, face.box) < config.minSharpness) return null

        val closest = student.templates.filter { it.model == modelId }.maxOf { cosineSimilarity(template, it.embedding) }
        if (closest >= config.learnMaxSimilarity) return null

        lastLearnedMs[student.id] = nowMs
        val learned = student.templates.filter { it.pose == LEARNED }
        val kept = if (learned.size >= config.learnMaxTemplates) learned.drop(1) else learned
        return student.copy(templates = enrolled + kept + FaceTemplate(template, LEARNED, modelId))
    }

    companion object {
        /** FaceTemplate.pose of templates added by learning. */
        const val LEARNED = Student.LEARNED_POSE
    }
}
