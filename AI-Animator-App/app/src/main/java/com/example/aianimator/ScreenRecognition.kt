package com.example.aianimator

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ScreenControlTarget {
    HEAD,
    TORSO,
    LEFT_ARM,
    RIGHT_ARM,
    LEFT_LEG,
    RIGHT_LEG,
    TURN_TOOL,
    MOVE_TOOL,
    X_AXIS,
    Y_AXIS,
    Z_AXIS,
    TIMELINE,
    PLAYHEAD,
    KEYFRAME,
    PLAY,
    PAUSE
}

enum class RecognitionScoreKind {
    TEMPORAL_STABILITY,
    ACCESSIBILITY_EXACT_LABEL
}

data class ScreenBoundingBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    fun isValidFor(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && left >= 0 && top >= 0 &&
            right > left && bottom > top && right <= width && bottom <= height

    fun intersectionOverUnion(other: ScreenBoundingBox): Float {
        val intersectionLeft = maxOf(left, other.left)
        val intersectionTop = maxOf(top, other.top)
        val intersectionRight = minOf(right, other.right)
        val intersectionBottom = minOf(bottom, other.bottom)
        val intersectionArea = maxOf(0, intersectionRight - intersectionLeft) *
            maxOf(0, intersectionBottom - intersectionTop)
        val thisArea = (right - left) * (bottom - top)
        val otherArea = (other.right - other.left) * (other.bottom - other.top)
        val union = thisArea + otherArea - intersectionArea
        return if (union <= 0) 0f else intersectionArea.toFloat() / union
    }
}

data class ScreenControlEvidence(
    val target: ScreenControlTarget,
    val confidence: Float,
    val unique: Boolean,
    val visible: Boolean,
    val boundingBox: ScreenBoundingBox? = null,
    val scoreKind: RecognitionScoreKind = RecognitionScoreKind.TEMPORAL_STABILITY,
    val spatiallyValidated: Boolean = false
)

fun ScreenControlEvidence.toDisplaySummary(): String {
    val scoreLabel = when (scoreKind) {
        RecognitionScoreKind.TEMPORAL_STABILITY -> "stability"
        RecognitionScoreKind.ACCESSIBILITY_EXACT_LABEL -> "match"
    }
    val bounds = boundingBox?.let { "box [${it.left},${it.top},${it.right},${it.bottom}]" }
        ?: "no bounding box"
    val ambiguity = if (unique) "" else " (ambiguous)"
    return "${target.name} - $scoreLabel ${(confidence * 100).roundToInt()}% - $bounds$ambiguity"
}

data class ScreenFrame(
    val width: Int,
    val height: Int,
    val rgbaPixels: ByteArray,
    val capturedAtMillis: Long
)

fun interface VisualScreenRecognizer {
    fun recognize(frame: ScreenFrame): List<ScreenControlEvidence>
}

internal data class ScreenTextCandidate(
    val target: ScreenControlTarget,
    val label: String,
    val boundingBox: ScreenBoundingBox
)

internal class TemporalScreenRecognitionConsensus(
    private val windowSize: Int = 3,
    private val minimumBoxIou: Float = 0.6f
) {
    private val recentFrames = ArrayDeque<List<ScreenTextCandidate>>()

    init {
        require(windowSize > 0)
        require(minimumBoxIou.isFinite() && minimumBoxIou in 0f..1f)
    }

    @Synchronized
    internal fun observe(frameCandidates: List<ScreenTextCandidate>): List<ScreenControlEvidence> {
        recentFrames.addLast(frameCandidates)
        while (recentFrames.size > windowSize) recentFrames.removeFirst()

        return frameCandidates.map { candidate ->
            val stableFrameCount = recentFrames.count { priorFrame ->
                priorFrame.any { prior ->
                    prior.target == candidate.target &&
                        prior.label == candidate.label &&
                        prior.boundingBox.intersectionOverUnion(candidate.boundingBox) >= minimumBoxIou
                }
            }
            ScreenControlEvidence(
                target = candidate.target,
                confidence = stableFrameCount.toFloat() / windowSize,
                unique = frameCandidates.count { it.target == candidate.target } == 1,
                visible = true,
                boundingBox = candidate.boundingBox,
                scoreKind = RecognitionScoreKind.TEMPORAL_STABILITY
            )
        }
    }
}

class OnDeviceTextScreenRecognizer internal constructor(
    private val consensus: TemporalScreenRecognitionConsensus = TemporalScreenRecognitionConsensus()
) : VisualScreenRecognizer, AutoCloseable {
    private val recognizer: TextRecognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override fun recognize(frame: ScreenFrame): List<ScreenControlEvidence> {
        require(frame.width > 0 && frame.height > 0)
        val pixelCount = frame.width.toLong() * frame.height.toLong()
        require(pixelCount <= MAX_FRAME_PIXELS)
        require(frame.rgbaPixels.size.toLong() == pixelCount * BYTES_PER_PIXEL)
        val imageSize = ScreenRecognitionImageSize.fitWithin(
            frame.width,
            frame.height,
            MAX_RECOGNITION_PIXELS
        )
        val bitmap = Bitmap.createBitmap(imageSize.width, imageSize.height, Bitmap.Config.ARGB_8888)
        var pixels: IntArray? = null
        try {
            val pixelData = rgbaToArgb(frame, imageSize.width, imageSize.height)
            pixels = pixelData
            bitmap.setPixels(
                pixelData,
                0,
                imageSize.width,
                0,
                0,
                imageSize.width,
                imageSize.height
            )
            val result = try {
                Tasks.await(
                    recognizer.process(InputImage.fromBitmap(bitmap, 0)),
                    OCR_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("On-device text recognition was interrupted.", error)
            } catch (error: Exception) {
                throw IllegalStateException(
                    "On-device text recognition failed: ${error.message ?: error.javaClass.simpleName}",
                    error
                )
            }
            val candidates = result.textBlocks
                .flatMap { it.lines }
                .mapNotNull { line ->
                    val normalized = line.text.trim().lowercase(Locale.ROOT)
                    val target = ScreenRecognitionPolicy.exactAccessibilityTarget(normalized)
                        ?: return@mapNotNull null
                    val bounds = line.boundingBox?.let {
                        ScreenBoundingBox(it.left, it.top, it.right, it.bottom)
                    }?.let { imageSize.toFrameBounds(it, frame.width, frame.height) }
                        ?: return@mapNotNull null
                    if (!bounds.isValidFor(frame.width, frame.height)) return@mapNotNull null
                    ScreenTextCandidate(target, normalized, bounds)
                }
            return consensus.observe(candidates)
        } finally {
            pixels?.fill(0)
            bitmap.recycle()
        }
    }

    override fun close() {
        recognizer.close()
    }

    private fun rgbaToArgb(frame: ScreenFrame, width: Int, height: Int): IntArray =
        IntArray(width * height) { index ->
            val targetX = index % width
            val targetY = index / width
            val sourceX = (targetX.toLong() * frame.width / width).toInt()
            val sourceY = (targetY.toLong() * frame.height / height).toInt()
            val offset = (sourceY * frame.width + sourceX) * BYTES_PER_PIXEL
            val red = frame.rgbaPixels[offset].toInt() and 0xFF
            val green = frame.rgbaPixels[offset + 1].toInt() and 0xFF
            val blue = frame.rgbaPixels[offset + 2].toInt() and 0xFF
            val alpha = frame.rgbaPixels[offset + 3].toInt() and 0xFF
            (alpha shl 24) or (red shl 16) or (green shl 8) or blue
        }

    companion object {
        private const val BYTES_PER_PIXEL = 4
        private const val MAX_FRAME_PIXELS = 8_000_000L
        private const val MAX_RECOGNITION_PIXELS = 3_000_000L
        private const val OCR_TIMEOUT_SECONDS = 5L
    }
}

internal data class ScreenRecognitionImageSize(val width: Int, val height: Int) {
    fun toFrameBounds(bounds: ScreenBoundingBox, frameWidth: Int, frameHeight: Int): ScreenBoundingBox {
        require(width > 0 && height > 0 && frameWidth > 0 && frameHeight > 0)
        return ScreenBoundingBox(
            left = (bounds.left.toLong() * frameWidth / width).toInt().coerceIn(0, frameWidth),
            top = (bounds.top.toLong() * frameHeight / height).toInt().coerceIn(0, frameHeight),
            right = ceil(bounds.right.toDouble() * frameWidth / width).toInt().coerceIn(0, frameWidth),
            bottom = ceil(bounds.bottom.toDouble() * frameHeight / height).toInt().coerceIn(0, frameHeight)
        )
    }

    companion object {
        fun fitWithin(width: Int, height: Int, maxPixels: Long): ScreenRecognitionImageSize {
            require(width > 0 && height > 0 && maxPixels > 0)
            val pixelCount = width.toLong() * height
            if (pixelCount <= maxPixels) return ScreenRecognitionImageSize(width, height)
            val scale = sqrt(maxPixels.toDouble() / pixelCount)
            var resizedWidth = (width * scale).roundToInt().coerceAtLeast(1)
            var resizedHeight = (height * scale).roundToInt().coerceAtLeast(1)
            while (resizedWidth.toLong() * resizedHeight > maxPixels) {
                if (resizedWidth >= resizedHeight) resizedWidth-- else resizedHeight--
            }
            return ScreenRecognitionImageSize(
                width = resizedWidth,
                height = resizedHeight
            )
        }
    }
}

object ScreenRecognitionPolicy {
    private const val ACTION_CONFIDENCE_THRESHOLD = 0.98f
    private const val MAX_LAYOUT_AGE_MS = 5_000L

    fun mayTarget(evidence: ScreenControlEvidence): Boolean =
        evidence.visible &&
            evidence.unique &&
            evidence.spatiallyValidated &&
            evidence.boundingBox != null &&
            evidence.confidence.isFinite() &&
            evidence.confidence >= ACTION_CONFIDENCE_THRESHOLD

    fun mayProcessFrame(
        projectionActive: Boolean,
        robloxForegroundFresh: Boolean,
        layoutMatches: Boolean
    ): Boolean = projectionActive && robloxForegroundFresh && layoutMatches

    fun layoutMatches(
        width: Int,
        height: Int,
        rotation: Int,
        expectedWidth: Int,
        expectedHeight: Int,
        expectedRotation: Int
    ): Boolean = width == expectedWidth && height == expectedHeight && rotation == expectedRotation

    fun isLayoutObservationFresh(observedAtMillis: Long, nowMillis: Long): Boolean =
        AccessibilityActionVerifier.isObservationRecent(observedAtMillis, nowMillis, MAX_LAYOUT_AGE_MS)

    fun exactAccessibilityTarget(label: String): ScreenControlTarget? =
        ACCESSIBILITY_LABELS[label.trim().lowercase(Locale.ROOT)]

    fun unresolvedTargets(evidence: List<ScreenControlEvidence>): Set<ScreenControlTarget> {
        val confidentTargets = evidence.filter(::mayTarget).mapTo(mutableSetOf()) { it.target }
        return ScreenControlTarget.values().toSet() - confidentTargets
    }

    private val ACCESSIBILITY_LABELS = mapOf(
        "head" to ScreenControlTarget.HEAD,
        "torso" to ScreenControlTarget.TORSO,
        "left arm" to ScreenControlTarget.LEFT_ARM,
        "right arm" to ScreenControlTarget.RIGHT_ARM,
        "left leg" to ScreenControlTarget.LEFT_LEG,
        "right leg" to ScreenControlTarget.RIGHT_LEG,
        "turn" to ScreenControlTarget.TURN_TOOL,
        "move" to ScreenControlTarget.MOVE_TOOL,
        "x" to ScreenControlTarget.X_AXIS,
        "y" to ScreenControlTarget.Y_AXIS,
        "z" to ScreenControlTarget.Z_AXIS,
        "x axis" to ScreenControlTarget.X_AXIS,
        "y axis" to ScreenControlTarget.Y_AXIS,
        "z axis" to ScreenControlTarget.Z_AXIS,
        "timeline" to ScreenControlTarget.TIMELINE,
        "playhead" to ScreenControlTarget.PLAYHEAD,
        "keyframe" to ScreenControlTarget.KEYFRAME,
        "play" to ScreenControlTarget.PLAY,
        "pause" to ScreenControlTarget.PAUSE
    )
}

internal object ScreenRecognitionCodec {
    fun encode(evidence: List<ScreenControlEvidence>): String = JSONArray().apply {
        evidence.forEach { item ->
            val box = item.boundingBox
            put(
                JSONObject()
                    .put("target", item.target.name)
                    .put("confidence", item.confidence.toDouble())
                    .put("unique", item.unique)
                    .put("visible", item.visible)
                    .put("scoreKind", item.scoreKind.name)
                    .put("spatiallyValidated", item.spatiallyValidated)
                    .put("box", box?.let {
                        JSONObject()
                            .put("left", it.left)
                            .put("top", it.top)
                            .put("right", it.right)
                            .put("bottom", it.bottom)
                    })
            )
        }
    }.toString()

    fun decode(encoded: String): List<ScreenControlEvidence> = try {
        val array = JSONArray(encoded)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val target = runCatching { ScreenControlTarget.valueOf(item.optString("target")) }
                .getOrNull() ?: return@mapNotNull null
            val scoreKind = runCatching {
                RecognitionScoreKind.valueOf(item.optString("scoreKind"))
            }.getOrNull() ?: return@mapNotNull null
            val boxJson = item.optJSONObject("box")
            val box = boxJson?.let {
                ScreenBoundingBox(
                    it.optInt("left", -1),
                    it.optInt("top", -1),
                    it.optInt("right", -1),
                    it.optInt("bottom", -1)
                )
            }
            val confidence = item.optDouble("confidence", Double.NaN).toFloat()
            if (!confidence.isFinite() || confidence !in 0f..1f) return@mapNotNull null
            ScreenControlEvidence(
                target = target,
                confidence = confidence,
                unique = item.optBoolean("unique", false),
                visible = item.optBoolean("visible", false),
                boundingBox = box,
                scoreKind = scoreKind,
                spatiallyValidated = item.optBoolean("spatiallyValidated", false)
            )
        }
    } catch (_: JSONException) {
        emptyList()
    }
}
