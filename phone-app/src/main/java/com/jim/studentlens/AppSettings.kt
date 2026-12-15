package com.jim.studentlens

import android.content.Context
import com.jim.studentlens.camera.PhoneCamera
import com.jim.studentlens.recognition.RecognitionMode

class AppSettings(context: Context) {

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var debugOverlay: Boolean
        get() = prefs.getBoolean(KEY_DEBUG, false)
        set(value) = prefs.edit().putBoolean(KEY_DEBUG, value).apply()

    /** Offers 5-pose multi-capture enrolment in addition to single-photo enrolment. */
    var multiCaptureEnrolment: Boolean
        get() = prefs.getBoolean(KEY_MULTI_CAPTURE, false)
        set(value) = prefs.edit().putBoolean(KEY_MULTI_CAPTURE, value).apply()

    /** Keeps extra templates of confidently recognised students (see TemplateLearner). */
    var learnFaces: Boolean
        get() = prefs.getBoolean(KEY_LEARN, true)
        set(value) = prefs.edit().putBoolean(KEY_LEARN, value).apply()

    /** Corridor mode (everyone) or class mode (only [classGroups]). */
    var mode: RecognitionMode
        get() = if (prefs.getString(KEY_MODE, null) == MODE_CLASS) RecognitionMode.Class(classGroups) else RecognitionMode.Corridor
        set(value) {
            prefs.edit().putString(KEY_MODE, if (value is RecognitionMode.Class) MODE_CLASS else MODE_CORRIDOR).apply()
            if (value is RecognitionMode.Class) classGroups = value.groups
        }

    /** The groups last chosen for class mode, offered again next time. */
    var classGroups: Set<String>
        get() = prefs.getStringSet(KEY_CLASS_GROUPS, emptySet())!!.toSet()
        set(value) = prefs.edit().putStringSet(KEY_CLASS_GROUPS, value).apply()

    var cameraChoice: PhoneCamera.Choice
        get() = PhoneCamera.Choice.entries.find { it.name == prefs.getString(KEY_CAMERA, null) } ?: PhoneCamera.Choice.BACK
        set(value) = prefs.edit().putString(KEY_CAMERA, value.name).apply()

    /** While attendance is on, room photos are taken at random moments (snapshot attendance). */
    var autoSnapshots: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SNAPSHOTS, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SNAPSHOTS, value).apply()

    // Lining the glasses' face boxes up with the real faces (set in Settings → Align glasses)
    /** The camera image is scaled to fill the glasses display, then by this factor. */
    var glassesZoom: Float
        get() = prefs.getFloat(KEY_GLASSES_ZOOM, 1f)
        set(value) = prefs.edit().putFloat(KEY_GLASSES_ZOOM, value).apply()

    /** Shift as a fraction of the glasses display width (+ = right). */
    var glassesOffsetX: Float
        get() = prefs.getFloat(KEY_GLASSES_X, 0f)
        set(value) = prefs.edit().putFloat(KEY_GLASSES_X, value).apply()

    /** Shift as a fraction of the glasses display height (+ = down). */
    var glassesOffsetY: Float
        get() = prefs.getFloat(KEY_GLASSES_Y, 0f)
        set(value) = prefs.edit().putFloat(KEY_GLASSES_Y, value).apply()

    private companion object {
        const val KEY_DEBUG = "debug_overlay"
        const val KEY_MULTI_CAPTURE = "multi_capture_enrolment"
        const val KEY_CAMERA = "camera"
        const val KEY_LEARN = "learn_faces"
        const val KEY_GLASSES_ZOOM = "glasses_zoom"
        const val KEY_GLASSES_X = "glasses_offset_x"
        const val KEY_GLASSES_Y = "glasses_offset_y"
        const val KEY_MODE = "mode"
        const val KEY_AUTO_SNAPSHOTS = "auto_snapshots"
        const val KEY_CLASS_GROUPS = "class_groups"
        const val MODE_CORRIDOR = "corridor"
        const val MODE_CLASS = "class"
    }
}
