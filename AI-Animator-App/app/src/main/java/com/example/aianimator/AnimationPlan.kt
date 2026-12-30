package com.example.aianimator

import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

data class AnimationKeyframe(
    val timeSeconds: Double,
    val part: String,
    val tool: String,
    val axis: String,
    val amount: Double,
    val note: String
)

data class AnimationPlan(
    val summary: String,
    val durationSeconds: Double,
    val keyframes: List<AnimationKeyframe>
)

class InvalidAnimationPlanException(message: String) : Exception(message)

object AnimationPromptValidator {
    fun validate(prompt: String): String? {
        val trimmed = prompt.trim()
        return when {
            trimmed.isEmpty() -> "Enter an animation prompt first."
            trimmed.length < 4 -> "Describe the movement with a little more detail."
            trimmed.length > 1_000 -> "Keep the prompt under 1,000 characters."
            else -> null
        }
    }
}

object AnimationPlanParser {
    private val parts = setOf("Head", "Torso", "Left Arm", "Right Arm", "Left Leg", "Right Leg")

    fun parse(json: String): AnimationPlan {
        val root = try {
            JSONObject(json)
        } catch (_: JSONException) {
            throw InvalidAnimationPlanException("The AI response was not valid JSON. Please try generating the plan again.")
        }

        val summary = root.opt("summary") as? String
            ?: throw InvalidAnimationPlanException("The animation plan is missing its summary.")
        val trimmedSummary = summary.trim()
        if (trimmedSummary.isEmpty()) throw InvalidAnimationPlanException("The animation plan is missing its summary.")

        val duration = (root.opt("duration_seconds") as? Number)?.toDouble() ?: Double.NaN
        if (!duration.isFinite() || duration <= 0.0) {
            throw InvalidAnimationPlanException("The plan needs a positive duration_seconds value.")
        }

        val framesJson = root.optJSONArray("keyframes")
            ?: throw InvalidAnimationPlanException("The plan is missing its keyframes array.")
        if (framesJson.length() !in 2..8) {
            throw InvalidAnimationPlanException("The plan must contain 2 to 8 keyframes. Please try again.")
        }

        val frames = (0 until framesJson.length()).map { index ->
            val frame = framesJson.optJSONObject(index)
                ?: throw InvalidAnimationPlanException("Keyframe ${index + 1} is not a JSON object.")
            val time = (frame.opt("time_seconds") as? Number)?.toDouble() ?: Double.NaN
            if (!time.isFinite() || time < 0.0 || time > duration) {
                throw InvalidAnimationPlanException("Keyframe ${index + 1} has a time outside the animation duration.")
            }
            val part = frame.opt("part") as? String ?: ""
            if (part !in parts) {
                throw InvalidAnimationPlanException("Keyframe ${index + 1} has an unsupported body part.")
            }
            val tool = frame.opt("tool") as? String ?: ""
            if (tool != "Turn" && tool != "Move") {
                throw InvalidAnimationPlanException("Keyframe ${index + 1} must use Turn or Move.")
            }
            val axis = frame.opt("axis") as? String ?: ""
            if (axis != "X" && axis != "Y" && axis != "Z") {
                throw InvalidAnimationPlanException("Keyframe ${index + 1} must use the X, Y, or Z axis.")
            }
            val amount = (frame.opt("amount") as? Number)?.toDouble() ?: Double.NaN
            if (!amount.isFinite()) {
                throw InvalidAnimationPlanException("Keyframe ${index + 1} needs a numeric amount.")
            }
            val amountLimit = if (tool == "Turn") 360.0 else 10_000.0
            if (kotlin.math.abs(amount) > amountLimit) {
                throw InvalidAnimationPlanException(
                    "Keyframe ${index + 1} has an amount outside the supported ${tool} range."
                )
            }
            val note = (frame.opt("note") as? String)?.trim().orEmpty()
            if (note.isEmpty()) {
                throw InvalidAnimationPlanException("Keyframe ${index + 1} is missing its note.")
            }
            AnimationKeyframe(time, part, tool, axis, amount, note)
        }

        if (frames.zipWithNext().any { (first, next) -> next.timeSeconds <= first.timeSeconds }) {
            throw InvalidAnimationPlanException("Keyframes must be in strictly increasing time order.")
        }
        return AnimationPlan(trimmedSummary, duration, frames)
    }
}

object AnimationPlanFormatter {
    fun format(plan: AnimationPlan): String = buildString {
        appendLine("ANIMATION PLAN")
        appendLine(plan.summary)
        appendLine("Duration: ${number(plan.durationSeconds)} seconds")
        appendLine()
        appendLine("In Animate It!, move the timeline scrubber to each time below, then tap the named body part on the character. Turn rotates that part; Move repositions it. Choose the listed tool and adjust the listed axis by the amount to create the keyframe.")
        appendLine()
        plan.keyframes.forEachIndexed { index, frame ->
            appendLine("${index + 1}. At ${number(frame.timeSeconds)}s — ${frame.part}")
            appendLine("   Tool: ${frame.tool} | Axis: ${frame.axis} | Amount: ${number(frame.amount)}")
            appendLine("   ${frame.note}")
        }
        appendLine()
        append("Press Play in Animate It! to preview. This app provides instructions only; it does not control Roblox.")
    }

    private fun number(value: Double): String = String.format(Locale.US, "%.2f", value)
        .trimEnd('0').trimEnd('.')
}
