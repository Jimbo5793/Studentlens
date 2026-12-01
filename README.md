# StudentLens

StudentLens is an Android app that helps lecturers put names to faces. Wearing Rokid AR glasses, a lecturer looks at a student and the student's name, group and year appear in the glasses.

This is my thesis project and is still in development.

## What it does

- **Recognises enrolled students** through the glasses' camera (or the phone's own camera) and shows a name card in the glasses and on the phone.
- **Aim with a dot.** The face closest to the dot in the middle of the view is the one identified. Other faces get a box but no name.
- **Never guesses.** A name is shown only when the match is strong, clearly better than every other student, and stable over several frames in a row. Otherwise nothing is shown.
- **Keeps the name while the person stays in view.** Once confirmed, the name follows that face as the head turns, until the face leaves the view or the dot moves to someone else.
- **Gets better with use.** When a student is recognised with high certainty, new views of their face (other angles, lighting) are added to their profile under strict rules.
- **Works offline and stores no photos.** Everything runs on the phone. Each face is stored only as a list of 128 numbers (a face template), never as an image.

## How it works

The Rokid glasses are tethered: they plug into the phone's USB-C port and act as a camera and a see-through display. All processing happens in the phone app.

For every camera frame:

1. **Detect** faces with Google ML Kit (on a reduced-size copy of the frame, for speed).
2. **Choose** the face closest to the dot, staying with the face already being followed unless another is clearly closer.
3. **Straighten and crop** that face: tilted heads are rotated level and the face is cut out at 112×112 pixels.
4. **Describe** it with MobileFaceNet (TensorFlow Lite), which turns the face into 128 numbers.
5. **Compare** those numbers with every enrolled student's templates (cosine similarity).
6. **Decide**: show a name only if the best score is at least 0.6, beats the runner-up by at least 0.1, and the same student wins 5 frames in a row. Then follow that face until it leaves the view.

**Enrolment** works from a gallery photo (such as an ID photo), a single camera photo, or a guided five-pose capture. Photos are checked for face size, sharpness and head angle before they are accepted.

**The glasses' display** shows up on the phone as an external screen. The app draws on it with Android's Presentation API: black is see-through, so only the face boxes, the dot and the name card are visible. **The glasses' camera** is a UVC webcam that Android doesn't offer to apps through its camera system, so the app reads it directly over USB with the UVCAndroid library. An in-app screen lines up the boxes in the glasses with the real faces seen through the lenses.

All thresholds are in `core/src/main/java/com/jim/studentlens/RecognitionConfig.kt`.

## Install

1. Download the latest `StudentLens-*.apk` from the [Releases](../../releases) page onto the phone and open it. Android will ask to allow installing apps from this source.
2. Open StudentLens and allow camera access.
3. Enrol students: **Enrol** → gallery photo, camera photo or five-pose capture. Students are stored on the phone only, so each phone starts empty.
4. Plug the Rokid glasses into the phone's USB-C port. If Samsung DeX starts, turn it off in quick settings so the glasses act as a second screen.
5. Tap **Camera → Rokid glasses camera** and allow USB access when asked.
6. Optional: **Settings → Align glasses…** to line up the boxes in the glasses with the real faces for the wearer.

Builds on the Releases page are signed with a development key. If a different build of StudentLens is already installed, uninstall it first (this deletes its enrolled students).

## Project structure

| Module | Contents |
|---|---|
| `core` | Recognition logic: detection, templates, matching rules, face following, learning, enrolment checks, student storage |
| `phone-app` | The app: screens, phone cameras, the glasses' USB camera and display, settings, diagnostics |
| `glasses-app` | Placeholder for glasses that run their own Android; not used with the Rokid glasses |
| `server` | Central database and API: teacher logins, groups, enrolled people and their templates (see [server/README.md](server/README.md)) |

## Requirements

- Android 8.0 (API 26) or newer; developed on a Samsung Galaxy S25 Ultra.
- For glasses mode: Rokid AR glasses connected by USB-C, with Samsung DeX turned off so the glasses act as a second screen.
- Android Studio to build (`./gradlew :phone-app:assembleDebug`).

## Tests

- `./gradlew :core:connectedDebugAndroidTest` – runs on a connected phone: when a name is shown, how it follows a face, which face the crosshair picks, learning, and the student file (including damaged files). Runs as a separate test app; the real app's students are not touched.
- `./gradlew :phone-app:testDebugUnitTest` – runs on the computer: the diagnostics log's size limit and summaries.

## Built with

- [ML Kit Face Detection](https://developers.google.com/ml-kit/vision/face-detection) – face detection and tracking
- [TensorFlow Lite](https://www.tensorflow.org/lite) – running the face model on the phone
- MobileFaceNet (from [Qualcomm AI Hub](https://aihub.qualcomm.com/)) – face templates
- [CameraX](https://developer.android.com/media/camera/camerax) – phone cameras
- [UVCAndroid](https://github.com/shiyinghan/UVCAndroid) – the glasses' USB camera

## Privacy

Face templates are biometric data. The app keeps them only in its private storage on the phone, never stores or sends images, and lets each student's data be deleted at any time. Using it with real students requires their consent and must follow the applicable data protection rules (e.g. GDPR).
