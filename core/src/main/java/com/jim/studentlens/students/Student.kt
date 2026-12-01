package com.jim.studentlens.students

/**
 * One enrolled face template: the 128 L2-normalised numbers from the model,
 * a label saying what it was made from (e.g. "PHOTO", "STRAIGHT", "LEARNED";
 * older files also have "PHOTO_MIRRORED"), and [model]: which model made it (FaceMatcher.modelId).
 * Templates of different models can't be compared. No image is ever stored.
 */
class FaceTemplate(
    val embedding: FloatArray,
    val pose: String,
    val model: String,
)

/**
 * What the teacher types in when enrolling. Staff members have no year.
 * Group names may contain letters, digits, hyphens and brackets, e.g.
 * "9723005", "9723005-1" or "9723005(a)".
 */
data class StudentDetails(
    val name: String,
    val group: String,
    val year: Int?,
    val isStaff: Boolean = false,
) {
    /** The card's second line: "9723005-1  ·  Year 2" or "9723005-1  ·  Staff". */
    val groupAndRole: String get() = "$group  ·  ${if (isStaff) "Staff" else "Year $year"}"

    companion object {
        val YEARS = 1..5
        private val GROUP = Regex("[A-Za-z0-9()\\-]{1,32}")

        fun isValidGroup(group: String): Boolean = GROUP.matches(group)
    }
}

/** How a student was enrolled – kept so the accuracy of the methods can be compared. */
enum class EnrolmentSource { GALLERY_PHOTO, CAMERA_PHOTO, MULTI_CAPTURE }

/** An enrolled student and their face templates. */
data class Student(
    val id: String,
    val details: StudentDetails,
    val source: EnrolmentSource,
    val templates: List<FaceTemplate>,
) {
    /**
     * True when none of the student's ENROLMENT templates (photo, poses – not
     * learned views) was made by [modelId]: then they can't be recognised by the
     * running model and need enrolling again. Their old templates are kept.
     */
    fun needsReEnrolment(modelId: String): Boolean =
        templates.none { it.model == modelId && it.pose != LEARNED_POSE }

    companion object {
        /** FaceTemplate.pose of templates added while recognising (TemplateLearner). */
        const val LEARNED_POSE = "LEARNED"
    }
}
