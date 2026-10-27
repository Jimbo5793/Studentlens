package com.jim.studentlens

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.camera.PhoneCamera
import com.jim.studentlens.display.FaceOverlayView
import com.jim.studentlens.display.PhoneScreen
import com.jim.studentlens.enrolment.CaptureOutcome
import com.jim.studentlens.enrolment.Enrolment
import com.jim.studentlens.enrolment.MultiCaptureEnrolment
import com.jim.studentlens.enrolment.PhotoLoader
import com.jim.studentlens.enrolment.SinglePhotoEnrolment
import com.jim.studentlens.recognition.OpenSourceMatcher
import com.jim.studentlens.recognition.RecognitionPipeline
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import com.jim.studentlens.students.StudentStore
import kotlin.concurrent.thread

/**
 * The app's only screen. It
 *  - checks the camera permission and starts the recognition pipeline,
 *  - decides which CameraSource, FaceMatcher and Display implementations are
 *    used (the only place in the app that does),
 *  - runs the phone UI: enrolment, student list, camera flip, settings.
 */
class MainActivity : ComponentActivity() {

    private val config = RecognitionConfig()
    private lateinit var settings: AppSettings
    private lateinit var store: StudentStore
    private lateinit var camera: PhoneCamera
    private lateinit var screen: PhoneScreen
    private lateinit var pipeline: RecognitionPipeline
    private var started = false

    /** Enrolment currently using the camera (single capture or multi-capture). */
    private var cameraEnrolment: Enrolment? = null
    /** Details typed in before the gallery picker was opened. */
    private var galleryDetails: StudentDetails? = null

    private lateinit var statusText: TextView
    private lateinit var mainBar: View
    private lateinit var enrolPanel: View
    private lateinit var enrolProgress: TextView
    private lateinit var enrolInstruction: TextView
    private lateinit var enrolFeedback: TextView
    private lateinit var captureButton: Button
    private lateinit var finishButton: Button

    // Shows the system "Allow camera?" dialog and receives the user's answer
    private val requestCameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            Log.i(TAG, "Camera permission granted: $granted")
            onPermissionResult(granted)
        }

    // Android's photo picker: no storage permission needed, the user picks one image
    private val pickPhoto =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val details = galleryDetails
            if (uri != null && details != null) enrolFromGalleryPhoto(uri, details)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViews()
        keepControlsClearOfSystemBars()

        settings = AppSettings(this)
        store = StudentStore(this)
        camera = PhoneCamera(this, this, findViewById<PreviewView>(R.id.previewView))
        screen = PhoneScreen(
            overlay = findViewById<FaceOverlayView>(R.id.faceOverlay),
            card = findViewById(R.id.studentCard),
            debugText = findViewById(R.id.debugText),
        )
        screen.setDebugEnabled(settings.debugOverlay)
        pipeline = RecognitionPipeline(camera, OpenSourceMatcher(this), screen, config)
        pipeline.students = store.students
        pipeline.onCaptureOutcome = { outcome -> runOnUiThread { onCaptureOutcome(outcome) } }

        findViewById<Button>(R.id.enrolButton).setOnClickListener { chooseEnrolmentMethod() }
        findViewById<Button>(R.id.studentsButton).setOnClickListener { showStudentList() }
        findViewById<Button>(R.id.flipButton).setOnClickListener { flipCamera() }
        findViewById<Button>(R.id.enrolFlipButton).setOnClickListener { flipCamera() }
        findViewById<Button>(R.id.settingsButton).setOnClickListener { showSettings() }
        findViewById<Button>(R.id.cancelButton).setOnClickListener { endCameraEnrolment() }
        captureButton.setOnClickListener { capture() }
        finishButton.setOnClickListener { cameraEnrolment?.let { confirmEnrolment(it) } }

        if (hasCameraPermission()) {
            onPermissionResult(true)
        } else {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    // Covers the case where the user denied first, then allowed it in Settings
    override fun onResume() {
        super.onResume()
        if (!started && hasCameraPermission()) {
            onPermissionResult(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (started) pipeline.stop()
    }

    // ---------- Camera permission ----------

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun onPermissionResult(granted: Boolean) {
        if (granted && !started) {
            started = true
            statusText.visibility = View.GONE
            mainBar.visibility = View.VISIBLE
            pipeline.start()
        } else if (!granted) {
            statusText.visibility = View.VISIBLE
        }
    }

    private fun flipCamera() {
        camera.switchCamera()
        screen.setMirrored(camera.useFrontCamera)
    }

    // ---------- Settings ----------

    private fun showSettings() {
        val labels = arrayOf("Debug overlay", "Multi-capture enrolment (5 poses)")
        val checked = booleanArrayOf(settings.debugOverlay, settings.multiCaptureEnrolment)
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                when (which) {
                    0 -> {
                        settings.debugOverlay = isChecked
                        screen.setDebugEnabled(isChecked)
                    }
                    1 -> settings.multiCaptureEnrolment = isChecked
                }
            }
            .setPositiveButton("Close", null)
            .show()
    }

    // ---------- Enrolment: choose method, enter details ----------

    /** Step 1: where does the face come from? */
    private fun chooseEnrolmentMethod() {
        val methods = mutableListOf("Pick a photo from the gallery", "Take one photo with the camera")
        if (settings.multiCaptureEnrolment) methods += "Multi-capture (5 poses)"

        AlertDialog.Builder(this)
            .setTitle("Enrol student")
            .setItems(methods.toTypedArray()) { _, index ->
                askForDetails { details ->
                    when (index) {
                        0 -> {
                            galleryDetails = details
                            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        1 -> startCameraEnrolment(SinglePhotoEnrolment(details, EnrolmentSource.CAMERA_PHOTO, config))
                        2 -> startCameraEnrolment(MultiCaptureEnrolment(details, config))
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Step 2: name, group and year, validated before continuing. */
    private fun askForDetails(onDone: (StudentDetails) -> Unit) {
        val nameInput = EditText(this).apply {
            hint = "Name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val groupInput = EditText(this).apply {
            hint = "Group (e.g. IT-21)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val yearInput = EditText(this).apply {
            hint = "Year (e.g. 2)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(nameInput)
            addView(groupInput)
            addView(yearInput)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Student details")
            .setView(form)
            .setPositiveButton("Continue", null) // click handler set below, so we can validate first
            .setNegativeButton("Cancel", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim()
                val group = groupInput.text.toString().trim()
                val year = yearInput.text.toString().toIntOrNull()
                when {
                    name.isEmpty() -> nameInput.error = "Required"
                    group.isEmpty() -> groupInput.error = "Required"
                    year == null || year !in 1..10 -> yearInput.error = "Enter a year from 1 to 10"
                    else -> {
                        dialog.dismiss()
                        onDone(StudentDetails(name, group, year))
                    }
                }
            }
        }
        dialog.show()
    }

    // ---------- Enrolment: gallery photo ----------

    private fun enrolFromGalleryPhoto(uri: Uri, details: StudentDetails) {
        Toast.makeText(this, "Checking photo…", Toast.LENGTH_SHORT).show()
        val enrolment = SinglePhotoEnrolment(details, EnrolmentSource.GALLERY_PHOTO, config)

        // Decoding and running the models takes a moment, so keep it off the UI thread
        thread {
            val outcome = try {
                val photo = CameraFrame(PhotoLoader.load(this, uri), timestampNanos = 0)
                pipeline.tryStillImage(photo, enrolment)
            } catch (e: Exception) {
                Log.e(TAG, "Could not read photo", e)
                CaptureOutcome.Rejected("Could not read this image")
            }
            runOnUiThread {
                when (outcome) {
                    is CaptureOutcome.Accepted -> confirmEnrolment(enrolment)
                    is CaptureOutcome.Rejected -> showPhotoRejected(outcome.reason)
                }
            }
        }
    }

    private fun showPhotoRejected(reason: String) {
        AlertDialog.Builder(this)
            .setTitle("Photo not usable")
            .setMessage(reason)
            .setPositiveButton("Pick another") { _, _ ->
                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Enrolment: camera (single capture or multi-capture) ----------

    private fun startCameraEnrolment(enrolment: Enrolment) {
        cameraEnrolment = enrolment
        pipeline.enrolment = enrolment
        mainBar.visibility = View.GONE
        enrolPanel.visibility = View.VISIBLE
        showFeedback("", Color.WHITE)
        updateEnrolPanel()
    }

    private fun capture() {
        captureButton.isEnabled = false
        showFeedback("Checking…", Color.WHITE)
        pipeline.requestCapture()
    }

    private fun onCaptureOutcome(outcome: CaptureOutcome) {
        val enrolment = cameraEnrolment ?: return
        when (outcome) {
            is CaptureOutcome.Accepted -> showFeedback("✓ ${outcome.message}", Color.rgb(0, 255, 102))
            is CaptureOutcome.Rejected -> showFeedback("✗ ${outcome.reason}", Color.rgb(255, 90, 90))
        }
        updateEnrolPanel()
        if (enrolment.isComplete) confirmEnrolment(enrolment)
    }

    private fun updateEnrolPanel() {
        val enrolment = cameraEnrolment ?: return
        val name = enrolment.details.name

        if (enrolment is MultiCaptureEnrolment) {
            val step = enrolment.currentStep
            enrolProgress.text = if (step != null) {
                "Capture ${enrolment.templates.size + 1} of ${enrolment.maxCaptures} (minimum ${config.minCaptures})  ·  $name"
            } else {
                "All ${enrolment.maxCaptures} captures done  ·  $name"
            }
            enrolInstruction.text = step?.instruction ?: "Done"
            finishButton.visibility = View.VISIBLE
            finishButton.isEnabled = enrolment.canFinish
        } else {
            enrolProgress.text = "Single photo  ·  $name"
            enrolInstruction.text = "Look straight at the camera"
            finishButton.visibility = View.GONE
        }
        captureButton.isEnabled = !enrolment.isComplete
    }

    private fun showFeedback(text: String, color: Int) {
        enrolFeedback.text = text
        enrolFeedback.setTextColor(color)
    }

    private fun endCameraEnrolment() {
        cameraEnrolment = null
        pipeline.enrolment = null
        enrolPanel.visibility = View.GONE
        mainBar.visibility = View.VISIBLE
    }

    // ---------- Enrolment: confirm and save ----------

    private fun confirmEnrolment(enrolment: Enrolment) {
        val d = enrolment.details
        val method = when (enrolment.source) {
            EnrolmentSource.GALLERY_PHOTO -> "gallery photo"
            EnrolmentSource.CAMERA_PHOTO -> "camera photo"
            EnrolmentSource.MULTI_CAPTURE -> "multi-capture"
        }
        val templates = if (enrolment is MultiCaptureEnrolment) {
            "Captures: ${enrolment.templates.size}"
        } else {
            "Captures: 1 (stored as ${enrolment.templates.size} templates: photo + mirror image)"
        }

        AlertDialog.Builder(this)
            .setTitle("Save this student?")
            .setMessage("Name: ${d.name}\nGroup: ${d.group}\nYear: ${d.year}\nMethod: $method\n$templates")
            .setCancelable(false)
            .setPositiveButton("Save") { _, _ ->
                store.add(enrolment.toStudent())
                pipeline.students = store.students
                Toast.makeText(this, "Saved ${d.name}", Toast.LENGTH_SHORT).show()
                Log.i(TAG, "Enrolled ${d.name} via $method with ${enrolment.templates.size} templates")
                endCameraEnrolment()
            }
            .setNegativeButton("Discard") { _, _ -> endCameraEnrolment() }
            .show()
    }

    // ---------- Student list ----------

    private fun showStudentList() {
        val students = store.students
        if (students.isEmpty()) {
            Toast.makeText(this, "No students enrolled yet", Toast.LENGTH_SHORT).show()
            return
        }
        val rows = students.map {
            "${it.details.name} – ${it.details.group}, year ${it.details.year} " +
                "(${it.source.name.lowercase().replace('_', ' ')}, ${it.templates.size} templates)"
        }
        AlertDialog.Builder(this)
            .setTitle("Enrolled students (tap to delete)")
            .setItems(rows.toTypedArray()) { _, index -> confirmDelete(students[index]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmDelete(student: Student) {
        AlertDialog.Builder(this)
            .setTitle("Delete ${student.details.name}?")
            .setMessage("Their face templates will be removed from this device.")
            .setPositiveButton("Delete") { _, _ ->
                store.delete(student.id)
                pipeline.students = store.students
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    // ---------- Layout helpers ----------

    private fun findViews() {
        statusText = findViewById(R.id.statusText)
        mainBar = findViewById(R.id.mainBar)
        enrolPanel = findViewById(R.id.enrolPanel)
        enrolProgress = findViewById(R.id.enrolProgress)
        enrolInstruction = findViewById(R.id.enrolInstruction)
        enrolFeedback = findViewById(R.id.enrolFeedback)
        captureButton = findViewById(R.id.captureButton)
        finishButton = findViewById(R.id.finishButton)
    }

    /** Android 15+ draws apps behind the status and navigation bars; pad the controls so they stay visible. */
    private fun keepControlsClearOfSystemBars() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.uiLayer)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    companion object {
        const val TAG = "StudentLens"
    }
}
