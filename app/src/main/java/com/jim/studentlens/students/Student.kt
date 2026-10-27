package com.jim.studentlens.students

/**
 * One enrolled face template: the 128 L2-normalised numbers from the model,
 * plus a label saying what it was made from (e.g. "PHOTO", "PHOTO_MIRRORED",
 * "STRAIGHT"). No image is ever stored.
 */
class FaceTemplate(
    val embedding: FloatArray,
    val pose: String,
)

/** What the teacher types in when enrolling. */
data class StudentDetails(
    val name: String,
    val group: String,
    val year: Int,
)

/** How a student was enrolled – kept so accuracy of the methods can be compared later. */
enum class EnrolmentSource { GALLERY_PHOTO, CAMERA_PHOTO, MULTI_CAPTURE }

/** An enrolled student and their face templates. */
data class Student(
    val id: String,
    val details: StudentDetails,
    val source: EnrolmentSource,
    val templates: List<FaceTemplate>,
)
