package com.jim.studentlens.display

import com.jim.studentlens.recognition.TrackedFace
import com.jim.studentlens.students.Student

/**
 * Where results are shown.
 *
 * Implementations (phone-app):
 *  - PhoneScreen    – draws on top of the camera preview
 *  - GlassesHud     – the glasses' display, an external screen over USB-C
 *  - RecognitionLog – writes results to the diagnostics file
 *
 * May be called from a background thread; implementations handle threading.
 */
interface Display {
    /**
     * Every face in view with its name, if confirmed. [primary] is the face
     * closest to the crosshair (or null if there is none).
     * [frameWidth]/[frameHeight] give the coordinate space of the boxes.
     */
    fun showFaces(faces: List<TrackedFace>, primary: TrackedFace?, frameWidth: Int, frameHeight: Int)

    /** Shows the info card for the primary face's [student], or hides it when null. Called every frame. */
    fun showCard(student: Student?)

    /** Called every frame; the display decides whether debug info is visible. */
    fun showDebug(info: DebugInfo)
}
