package com.jim.studentlens.enrolment

/** Result of one capture attempt: accepted, or rejected with a reason for the user. */
sealed interface CaptureOutcome {
    data class Accepted(val message: String) : CaptureOutcome
    data class Rejected(val reason: String) : CaptureOutcome
}
