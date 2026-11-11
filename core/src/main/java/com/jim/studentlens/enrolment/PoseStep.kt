package com.jim.studentlens.enrolment

/**
 * The guided capture steps, in order. Different head angles give templates
 * that still match when the student is not looking straight at the teacher.
 *
 * Left/right are deliberately "one side / the other side": with the front
 * camera the preview is mirrored, so "left" would be confusing.
 */
enum class PoseStep(val instruction: String) {
    STRAIGHT("Look straight at the camera"),
    TURN_ONE_SIDE("Turn your head slightly to one side"),
    TURN_OTHER_SIDE("Now turn slightly to the other side"),
    CHIN_UP("Tilt your chin slightly up"),
    CHIN_DOWN("Tilt your chin slightly down"),
}
