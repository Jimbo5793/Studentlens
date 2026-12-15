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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.jim.studentlens.attendance.AttendanceStore
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.camera.PhoneCamera
import com.jim.studentlens.display.BothDisplays
import com.jim.studentlens.display.FaceOverlayView
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.display.PhoneScreen
import com.jim.studentlens.enrolment.CaptureOutcome
import com.jim.studentlens.enrolment.Enrolment
import com.jim.studentlens.enrolment.MultiCaptureEnrolment
import com.jim.studentlens.enrolment.PhotoLoader
import com.jim.studentlens.enrolment.SinglePhotoEnrolment
import com.jim.studentlens.features.FeatureSwitcher
import com.jim.studentlens.features.FocusFeature
import com.jim.studentlens.features.HeatmapFeature
import com.jim.studentlens.features.PhonePanel
import com.jim.studentlens.features.TeleprompterFeature
import com.jim.studentlens.features.TranslationFeature
import com.jim.studentlens.display.HeatmapView
import com.jim.studentlens.gestures.HandGestures
import com.jim.studentlens.recognition.OpenSourceMatcher
import com.jim.studentlens.recognition.RecognitionPipeline
import com.jim.studentlens.recognition.TemplateLearner
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import com.jim.studentlens.students.StudentStore
import java.util.Locale
import kotlin.concurrent.thread

/**
 * The app's only screen. It
 *  - checks the camera permission and starts the recognition pipeline,
 *  - decides which CameraSource, FaceMatcher and Display implementations are
 *    used (the only place in the app that does),
 *  - runs the phone UI: enrolment, student list, camera choice, settings,
 *    mode and attendance (see ModeAndAttendance), and the modes that run
 *    alongside face recognition (see FeatureSwitcher),
 *  - shows the student card on the Rokid glasses when they are plugged in
 *    (their screen is an external display, their camera a USB camera).
 */
class MainActivity : ComponentActivity() {

    private val config = RecognitionConfig()
    private lateinit var settings: AppSettings
    private lateinit var store: StudentStore
    private lateinit var camera: PhoneCamera
    private lateinit var screen: PhoneScreen
    private lateinit var glassesHud: GlassesHud
    private lateinit var diagnostics: Diagnostics
    private lateinit var pipeline: RecognitionPipeline
    private lateinit var attendanceStore: AttendanceStore
    private lateinit var modes: ModeAndAttendance
    private lateinit var accuracy: AccuracyCheck
    private lateinit var switcher: FeatureSwitcher
    private var started = false

    /** Enrolment currently using the camera (single capture or multi-capture). */
    private var cameraEnrolment: Enrolment? = null
    /** Details typed in before the gallery picker was opened. */
    private var galleryDetails: StudentDetails? = null
    /** Set while an existing student is being enrolled again (new templates, same id and details). */
    private var reEnrolling: Student? = null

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
        diagnostics = Diagnostics(this)
        diagnostics.start()
        store = StudentStore(this)
        store.loadProblem?.let { showLoadProblem(it) }
        camera = PhoneCamera(this, this, findViewById<PreviewView>(R.id.previewView), findViewById(R.id.glassesPreview))
        screen = PhoneScreen(
            overlay = findViewById<FaceOverlayView>(R.id.faceOverlay),
            card = findViewById(R.id.studentCard),
            debugText = findViewById(R.id.debugText),
        )
        screen.setDebugEnabled(settings.debugOverlay)
        camera.onError = { message ->
            diagnostics.log("camera error: $message")
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
        selectCamera(settings.cameraChoice)

        glassesHud = GlassesHud(this)
        glassesHud.setAlignment(settings.glassesZoom, settings.glassesOffsetX, settings.glassesOffsetY)
        glassesHud.onConnectionChanged = { connected ->
            diagnostics.log("glasses HUD ${if (connected) "shown on external display" else "gone"}")
            Toast.makeText(this, if (connected) "Glasses display connected" else "Glasses display disconnected", Toast.LENGTH_SHORT).show()
        }
        glassesHud.start()
        // Messages flashed in the glasses also show on the phone, e.g. while testing without the glasses
        val flashText = findViewById<TextView>(R.id.flashText)
        val hideFlash = Runnable { flashText.visibility = View.GONE }
        glassesHud.onFlash = { text, ms ->
            flashText.text = text
            flashText.visibility = View.VISIBLE
            flashText.removeCallbacks(hideFlash)
            flashText.postDelayed(hideFlash, ms)
        }

        pipeline = RecognitionPipeline(
            camera, OpenSourceMatcher(this), BothDisplays(screen, glassesHud, RecognitionLog(diagnostics::log)), config,
        )
        pipeline.students = store.students
        pipeline.onCaptureOutcome = { outcome -> runOnUiThread { onCaptureOutcome(outcome) } }
        pipeline.learning = settings.learnFaces
        pipeline.debugDetails = settings.debugOverlay
        pipeline.onTemplateLearned = { student -> runOnUiThread { saveLearned(student) } }
        showStudentsNeedingReEnrolment()

        attendanceStore = AttendanceStore(filesDir, config.reviewMinChecks)
        attendanceStore.loadProblem?.let { showLoadProblem(it) }
        val modeChip = findViewById<TextView>(R.id.modeChip)
        val attendanceButton = findViewById<Button>(R.id.attendanceButton)
        modes = ModeAndAttendance(this, settings, store, attendanceStore, pipeline, glassesHud, diagnostics, modeChip,
            attendanceButton, camera, config)
        modes.isEnrolling = { cameraEnrolment != null }
        modes.start()

        // Modes alongside face recognition: shared blocks (frames, glasses, phone panel, gestures) handed in
        val panel = PhonePanel(findViewById(R.id.featurePanel))
        val gestures = HandGestures(this)
        pipeline.onFrameProcessed = gestures::onFrame
        val refresh = { if (::switcher.isInitialized) switcher.refresh() }
        val heatmap = HeatmapFeature(this, pipeline, glassesHud, findViewById<HeatmapView>(R.id.heatmap), diagnostics, refresh,
            takeSnapshot = { modes.takeSnapshot(manual = true) })
        modes.onSnapshot = heatmap::onSnapshot
        switcher = FeatureSwitcher(
            this,
            listOf(
                TeleprompterFeature(this, glassesHud, panel, diagnostics, refresh),
                TranslationFeature(this, glassesHud, panel, diagnostics, debugging = { settings.debugOverlay }, onChanged = refresh),
                heatmap,
                FocusFeature(this, pipeline, camera, glassesHud, modes, diagnostics, refresh),
            ),
            gestures, glassesHud, findViewById(R.id.featureLine), diagnostics,
        )
        switcher.start()
        modeChip.setOnClickListener { modes.chooseMode() }
        accuracy = AccuracyCheck(this, store, pipeline, diagnostics)
        // Accuracy measurement started over USB (see AccuracyCheck)
        intent.getStringExtra(AccuracyCheck.INTENT_EXTRA)?.let { which -> statusText.post { accuracy.runFromIntent(which) } }
        attendanceButton.setOnClickListener { modes.onAttendanceButton() }

        findViewById<Button>(R.id.enrolButton).setOnClickListener { chooseEnrolmentMethod() }
        findViewById<Button>(R.id.menuButton).setOnClickListener { showMenu(it) }
        findViewById<Button>(R.id.enrolCameraButton).setOnClickListener { chooseCamera() }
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

    // Attendance is written in the background; make sure it is all saved before the app may be closed
    override fun onStop() {
        super.onStop()
        attendanceStore.flush()
    }

    override fun onDestroy() {
        super.onDestroy()
        modes.release()
        switcher.release()
        glassesHud.stop()
        diagnostics.stop()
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
            findViewById<View>(R.id.modeChip).visibility = View.VISIBLE
            pipeline.start()
        } else if (!granted) {
            statusText.visibility = View.VISIBLE
        }
    }

    // ---------- Menu ----------

    /** Everything that isn't needed during a lecture lives here, to keep the screen clear. */
    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Modes…").setOnMenuItemClickListener { switcher.chooseModes(); true }
            menu.add("Students").setOnMenuItemClickListener { showStudentList(); true }
            menu.add("Camera").setOnMenuItemClickListener { chooseCamera(); true }
            menu.add("Attendance lists").setOnMenuItemClickListener { modes.showSessions(); true }
            menu.add("Settings").setOnMenuItemClickListener { showSettings(); true }
            menu.add("Accuracy check").setOnMenuItemClickListener { accuracy.showMenu(); true }
            show()
        }
    }

    // ---------- Camera choice ----------

    private fun chooseCamera() {
        diagnostics.snapshot("camera menu opened; CameraX sees ${camera.describeCameras()}")
        val choices = PhoneCamera.Choice.entries
        val labels = choices.map { choice ->
            if (choice == PhoneCamera.Choice.GLASSES && !camera.hasGlassesCamera()) "${choice.label} (not plugged in)"
            else choice.label
        }
        AlertDialog.Builder(this)
            .setTitle("Camera")
            .setSingleChoiceItems(labels.toTypedArray(), choices.indexOf(camera.choice)) { dialog, index ->
                dialog.dismiss()
                selectCamera(choices[index])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun selectCamera(choice: PhoneCamera.Choice) {
        diagnostics.log("camera chosen: $choice")
        settings.cameraChoice = choice
        camera.select(choice)
        screen.setMirrored(choice == PhoneCamera.Choice.FRONT)
        // The glasses camera's wide image is shown whole on the upright phone (cropping it was grainy)
        screen.setFit(choice == PhoneCamera.Choice.GLASSES)
        findViewById<HeatmapView>(R.id.heatmap).fit = choice == PhoneCamera.Choice.GLASSES
    }

    // ---------- Settings ----------

    private fun showSettings() {
        val labels = arrayOf("Debug overlay", "Multi-capture enrolment (5 poses)", "Learn faces while recognising")
        val checked = booleanArrayOf(settings.debugOverlay, settings.multiCaptureEnrolment, settings.learnFaces)
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                when (which) {
                    0 -> {
                        settings.debugOverlay = isChecked
                        screen.setDebugEnabled(isChecked)
                        pipeline.debugDetails = isChecked
                    }
                    1 -> settings.multiCaptureEnrolment = isChecked
                    2 -> {
                        settings.learnFaces = isChecked
                        pipeline.learning = isChecked
                    }
                }
            }
            .setNeutralButton("Align glasses…") { _, _ -> showGlassesAlignment() }
            .setPositiveButton("Close", null)
            .show()
    }

    /**
     * Lines the glasses' face boxes up with the real faces: while someone wears
     * the glasses and looks at a face, nudge the boxes until they sit on it.
     * Changes show in the glasses immediately and are saved.
     */
    private fun showGlassesAlignment() {
        val values = TextView(this).apply {
            setPadding(48, 16, 48, 16)
            textSize = 15f
        }
        fun apply(zoom: Float, x: Float, y: Float) {
            settings.glassesZoom = zoom.coerceIn(0.5f, 3f)
            settings.glassesOffsetX = x.coerceIn(-0.5f, 0.5f)
            settings.glassesOffsetY = y.coerceIn(-0.5f, 0.5f)
            glassesHud.setAlignment(settings.glassesZoom, settings.glassesOffsetX, settings.glassesOffsetY)
            values.text = "Size %.2f×   right %+.0f%%   down %+.0f%%".format(Locale.US,
                settings.glassesZoom, settings.glassesOffsetX * 100, settings.glassesOffsetY * 100)
        }
        fun nudge(dZoom: Float = 1f, dx: Float = 0f, dy: Float = 0f) =
            apply(settings.glassesZoom * dZoom, settings.glassesOffsetX + dx, settings.glassesOffsetY + dy)

        fun row(vararg buttons: Pair<String, () -> Unit>) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            buttons.forEach { (label, action) ->
                addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { action() }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }

        val step = 0.01f
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 8, 32, 0)
            addView(TextView(this@MainActivity).apply {
                text = "Wear the glasses and look at a face. Move the box until it sits on the real face. " +
                    "It will be most accurate at the distance you set it at."
                setPadding(16, 0, 16, 8)
            })
            addView(values)
            addView(row("Smaller" to { nudge(dZoom = 1 / 1.05f) }, "Bigger" to { nudge(dZoom = 1.05f) }))
            addView(row("↑" to { nudge(dy = -step) }, "↓" to { nudge(dy = step) }))
            addView(row("←" to { nudge(dx = -step) }, "→" to { nudge(dx = step) }))
            addView(row("Reset" to { apply(1f, 0f, 0f) }))
        }
        apply(settings.glassesZoom, settings.glassesOffsetX, settings.glassesOffsetY)

        AlertDialog.Builder(this)
            .setTitle("Align glasses")
            .setView(form)
            .setPositiveButton("Done", null)
            .show()
    }

    // ---------- Enrolment: choose method, enter details ----------

    /** Step 1: where does the face come from? */
    private fun chooseEnrolmentMethod() {
        reEnrolling = null
        chooseMethod("Enrol student") { onDetails -> askForDetails(onDetails) }
    }

    /** Enrols [student] again – new templates; id, name, group and year stay the same. */
    private fun startReEnrolment(student: Student) {
        reEnrolling = student
        chooseMethod("Re-enrol ${student.details.name}") { onDetails -> onDetails(student.details) }
    }

    /** Step 1: where does the face come from? [details] supplies name, group and year. */
    private fun chooseMethod(title: String, details: ((StudentDetails) -> Unit) -> Unit) {
        val methods = mutableListOf("Pick a photo from the gallery", "Take one photo with the camera")
        if (settings.multiCaptureEnrolment) methods += "Multi-capture (5 poses)"

        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(methods.toTypedArray()) { _, index ->
                details { details ->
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

    /** Step 2: name, group and year (or staff), validated before continuing. */
    private fun askForDetails(onDone: (StudentDetails) -> Unit) {
        val nameInput = EditText(this).apply {
            hint = "Name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val groupInput = EditText(this).apply {
            hint = "Group (e.g. 9723005 or 9723005-1)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val yearInput = EditText(this).apply {
            hint = "Year (1–5)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val staffBox = CheckBox(this).apply {
            text = "Staff member (no year)"
            setOnCheckedChangeListener { _, staff ->
                yearInput.isEnabled = !staff
                if (staff) {
                    yearInput.text.clear()
                    yearInput.error = null
                }
            }
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(nameInput)
            addView(groupInput)
            addView(staffBox)
            addView(yearInput)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Student details")
            .setView(form)
            .setPositiveButton("Continue", null) // click handler set below, so we can validate first
            .setNegativeButton("Cancel", null)
            .create()

        // A name that is already enrolled needs a second tap on Continue (two students may share a name)
        var allowedDuplicate: String? = null
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameInput.text.toString().trim().replace(Regex("\\s+"), " ")
                val group = groupInput.text.toString().trim()
                val staff = staffBox.isChecked
                val year = if (staff) null else yearInput.text.toString().toIntOrNull()
                val years = StudentDetails.YEARS
                val existing = store.findByName(name)
                when {
                    name.isEmpty() -> nameInput.error = "Required"
                    group.isEmpty() -> groupInput.error = "Required"
                    !StudentDetails.isValidGroup(group) ->
                        groupInput.error = "Use only letters, digits, hyphens and brackets, e.g. 9723005-1 or 9723005(a)"
                    !staff && (year == null || year !in years) ->
                        yearInput.error = "Enter a year from ${years.first} to ${years.last}"
                    existing != null && existing.details.group.equals(group, ignoreCase = true) ->
                        nameInput.error = "${existing.details.name} (${existing.details.group}) is already enrolled. " +
                            "Delete them in Students first to enrol again."
                    existing != null && StudentStore.normaliseName(name) != allowedDuplicate -> {
                        allowedDuplicate = StudentStore.normaliseName(name)
                        nameInput.error = "A student with this name is already enrolled " +
                            "(${existing.details.groupAndRole}). Tap Continue again to enrol anyway."
                    }
                    else -> {
                        dialog.dismiss()
                        onDone(StudentDetails(name, group, year, staff))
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
        reEnrolling = null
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
            "Captures: 1"
        }

        val existing = reEnrolling
        AlertDialog.Builder(this)
            .setTitle(if (existing != null) "Replace ${d.name}'s face templates?" else "Save this student?")
            .setMessage("Name: ${d.name}\nGroup: ${d.group}\n${if (d.isStaff) "Staff" else "Year: ${d.year}"}\nMethod: $method\n$templates")
            .setCancelable(false)
            .setPositiveButton("Save") { _, _ ->
                // Re-enrolment replaces all templates (old-model ones are no use any more) but keeps the
                // student's id, so attendance records still point to them
                val saved = if (existing != null) store.update(existing.copy(source = enrolment.source, templates = enrolment.templates))
                else store.add(enrolment.toStudent())
                reEnrolling = null
                pipeline.students = store.students
                modes.refresh()
                if (saved) Toast.makeText(this, "Saved ${d.name}", Toast.LENGTH_SHORT).show() else warnNotSaved()
                Log.i(TAG, "Enrolled ${d.name} via $method with ${enrolment.templates.size} templates")
                endCameraEnrolment()
            }
            .setNegativeButton("Discard") { _, _ ->
                reEnrolling = null
                endCameraEnrolment()
            }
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
            val learned = it.templates.count { t -> t.pose == TemplateLearner.LEARNED }
            (if (it.needsReEnrolment(pipeline.modelId)) "⚠ NEEDS RE-ENROLLING · " else "") +
                "${it.details.name} – ${it.details.groupAndRole} " +
                "(${it.source.name.lowercase().replace('_', ' ')}, ${it.templates.size - learned} enrolled + $learned learned templates)"
        }
        AlertDialog.Builder(this)
            .setTitle("Enrolled students (tap one for options)")
            .setItems(rows.toTypedArray()) { _, index -> studentOptions(students[index]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun studentOptions(student: Student) {
        AlertDialog.Builder(this)
            .setTitle(student.details.name)
            .setItems(arrayOf("Re-enrol (new face photo)", "Forget learned views", "Delete")) { _, which ->
                when (which) {
                    0 -> startReEnrolment(student)
                    1 -> {
                        if (!store.update(student.copy(templates = student.templates.filter { it.pose != TemplateLearner.LEARNED }))) warnNotSaved()
                        pipeline.students = store.students
                        Toast.makeText(this, "Learned templates of ${student.details.name} removed", Toast.LENGTH_SHORT).show()
                    }
                    2 -> confirmDelete(student)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmDelete(student: Student) {
        AlertDialog.Builder(this)
            .setTitle("Delete ${student.details.name}?")
            .setMessage("Their face templates will be removed from this device.")
            .setPositiveButton("Delete") { _, _ ->
                if (!store.delete(student.id)) warnNotSaved()
                pipeline.students = store.students
                modes.refresh()
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    /**
     * After the face model changed (see MobileFaceNetEmbedder.MODEL_ID), students
     * enrolled with the old one can't be recognised until they are enrolled again.
     * Says who; nothing is deleted.
     */
    private fun showStudentsNeedingReEnrolment() {
        val outdated = store.students.filter { it.needsReEnrolment(pipeline.modelId) }
        if (outdated.isEmpty()) return
        diagnostics.log("${outdated.size} students need re-enrolling: ${outdated.joinToString { it.details.name }}")
        AlertDialog.Builder(this)
            .setTitle("${outdated.size} students need re-enrolling")
            .setMessage(
                "Face recognition was improved, and these students were enrolled with the old version, " +
                    "so they won't be recognised until they are enrolled again:\n\n" +
                    outdated.joinToString("\n") { "• ${it.details.name} (${it.details.groupAndRole})" } +
                    "\n\nNothing was deleted. Open Menu → Students, tap a name and choose Re-enrol."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    /** A recognised student gained a template (pipeline learning); save it so it lasts. */
    private fun saveLearned(student: Student) {
        val saved = store.update(student)
        pipeline.students = store.students
        val learned = student.templates.count { it.pose == TemplateLearner.LEARNED }
        diagnostics.log("learned a new view of ${student.details.name} ($learned learned templates)" +
            if (saved) "" else " – NOT SAVED, the student file could not be written")
    }

    /** The student file could not be written (e.g. storage full); the change only lasts until the app closes. */
    private fun warnNotSaved() {
        diagnostics.log("could not write the student file")
        Toast.makeText(this, "Could not save the student list – the change will be lost when the app closes", Toast.LENGTH_LONG).show()
    }

    /** The student file was damaged on start-up (see StudentStore). */
    private fun showLoadProblem(problem: String) {
        diagnostics.log("student file problem: ${problem.replace('\n', ' ')}")
        AlertDialog.Builder(this)
            .setTitle("Student list problem")
            .setMessage(problem)
            .setPositiveButton("OK", null)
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
