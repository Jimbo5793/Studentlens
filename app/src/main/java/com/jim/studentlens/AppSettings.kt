package com.jim.studentlens

import android.content.Context

class AppSettings(context: Context) {

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var debugOverlay: Boolean
        get() = prefs.getBoolean(KEY_DEBUG, false)
        set(value) = prefs.edit().putBoolean(KEY_DEBUG, value).apply()

    /** Offers 5-pose multi-capture enrolment in addition to single-photo enrolment. */
    var multiCaptureEnrolment: Boolean
        get() = prefs.getBoolean(KEY_MULTI_CAPTURE, false)
        set(value) = prefs.edit().putBoolean(KEY_MULTI_CAPTURE, value).apply()

    private companion object {
        const val KEY_DEBUG = "debug_overlay"
        const val KEY_MULTI_CAPTURE = "multi_capture_enrolment"
    }
}
