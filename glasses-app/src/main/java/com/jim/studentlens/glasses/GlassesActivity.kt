package com.jim.studentlens.glasses

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

/**
 * Placeholder screen for a standalone glasses app, for glasses that run their
 * own Android. Not used with the tethered Rokid glasses: with those,
 * everything runs in phone-app.
 */
class GlassesActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "StudentLens glasses"
            textSize = 32f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.BLACK)
            gravity = Gravity.CENTER
        })
    }
}
