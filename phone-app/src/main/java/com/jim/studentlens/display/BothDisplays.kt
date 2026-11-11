package com.jim.studentlens.display

import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.students.Student

/** Sends every result to several displays, e.g. the phone screen and the glasses. */
class BothDisplays(private vararg val displays: Display) : Display {

    override fun showFaces(faces: List<FaceResult>, primary: FaceResult?, frameWidth: Int, frameHeight: Int) =
        displays.forEach { it.showFaces(faces, primary, frameWidth, frameHeight) }

    override fun showCard(student: Student?) = displays.forEach { it.showCard(student) }

    override fun showDebug(info: DebugInfo) = displays.forEach { it.showDebug(info) }
}
