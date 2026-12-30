package com.example.aianimator

import kotlin.math.abs

object AccessibilityActionVerifier {
    enum class Decision {
        VERIFIED,
        RETRY,
        TIMED_OUT
    }

    fun isSelected(selected: Boolean, checked: Boolean): Boolean = selected || checked

    fun isUnambiguousCandidateCount(count: Int): Boolean = count == 1

    fun isObservationRecent(
        observedAtMillis: Long,
        nowMillis: Long,
        maximumAgeMillis: Long
    ): Boolean {
        val age = nowMillis - observedAtMillis
        return observedAtMillis > 0L && maximumAgeMillis >= 0L && age in 0..maximumAgeMillis
    }

    fun verificationDecision(
        verified: Boolean,
        attempts: Int,
        maximumAttempts: Int
    ): Decision = when {
        verified -> Decision.VERIFIED
        attempts >= maximumAttempts -> Decision.TIMED_OUT
        else -> Decision.RETRY
    }

    fun timelineMatches(
        current: Float,
        minimum: Float,
        maximum: Float,
        progressPercent: Int,
        toleranceFraction: Float = 0.02f
    ): Boolean {
        if (!current.isFinite() || !minimum.isFinite() || !maximum.isFinite() ||
            maximum <= minimum || progressPercent !in 0..100 ||
            !toleranceFraction.isFinite() || toleranceFraction < 0f
        ) return false
        val target = minimum + (maximum - minimum) * progressPercent / 100f
        return isNearTimelineValue(current, target, minimum, maximum, toleranceFraction)
    }

    fun isNearTimelineValue(
        current: Float,
        target: Float,
        minimum: Float,
        maximum: Float,
        toleranceFraction: Float = 0.02f
    ): Boolean {
        if (!current.isFinite() || !target.isFinite() || !minimum.isFinite() ||
            !maximum.isFinite() || maximum <= minimum ||
            !toleranceFraction.isFinite() || toleranceFraction < 0f
        ) return false
        val tolerance = (maximum - minimum) * toleranceFraction
        return abs(current - target) <= tolerance
    }

    fun isPreviewPlaying(pauseControlFound: Boolean): Boolean = pauseControlFound
}
