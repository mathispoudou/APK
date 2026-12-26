package com.mtgscanner.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicBoolean

class CardTextAnalyzer(
    private val isEnabled: () -> Boolean,
    private val cooldownMs: Long = 5000L,
    private val minIntervalMs: Long = 1500L,
    private val rotationCompensationDeg: Float = -90f,
    private val onRotationStatus: (rotationApplied: Boolean) -> Unit = {},
    private val onCandidateDetected: (rawTitle: String, normalizedKey: String) -> Unit
) : ImageAnalysis.Analyzer {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val isProcessing = AtomicBoolean(false)
    private var lastAnalysisTime = 0L
    private val recentCards = LinkedHashMap<String, Long>()

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        val now = System.currentTimeMillis()
        if (!isEnabled() || now - lastAnalysisTime < minIntervalMs || !isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessing.set(false)
            imageProxy.close()
            return
        }

        lastAnalysisTime = now
        val rotation = imageProxy.imageInfo.rotationDegrees

        val cropResult = cropAndRotateTitleBand(imageProxy)
        val bitmapToProcess = cropResult.bitmap
        val inputImage = if (bitmapToProcess != null) {
            InputImage.fromBitmap(bitmapToProcess, 0)
        } else {
            InputImage.fromMediaImage(mediaImage, rotation)
        }

        onRotationStatus(cropResult.rotationApplied)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val candidate = extractTitleLine(visionText.text)
                val normalized = normalizeTitle(candidate)
                if (normalized.length >= 3 && !isDuplicate(normalized, now)) {
                    recordCard(normalized, now)
                    onCandidateDetected(candidate, normalized)
                }
            }
            .addOnCompleteListener {
                bitmapToProcess?.recycle()
                imageProxy.close()
                isProcessing.set(false)
            }
    }

    private data class CropResult(val bitmap: Bitmap?, val rotationApplied: Boolean)

    private fun cropAndRotateTitleBand(imageProxy: ImageProxy): CropResult {
        return try {
            val yuv = imageProxyToNv21(imageProxy) ?: return CropResult(null, false)
            val image = YuvImage(yuv, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
            val out = ByteArrayOutputStream()
            val fullRect = Rect(0, 0, imageProxy.width, imageProxy.height)
            image.compressToJpeg(fullRect, 90, out)
            val bytes = out.toByteArray()
            val fullBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return CropResult(null, false)

            val matrix = Matrix().apply { postRotate(rotationCompensationDeg) }
            val rotatedBitmap = Bitmap.createBitmap(
                fullBitmap,
                0,
                0,
                fullBitmap.width,
                fullBitmap.height,
                matrix,
                true
            )
            if (rotatedBitmap != fullBitmap) {
                fullBitmap.recycle()
            }

            val left = (rotatedBitmap.width * 0.05f).toInt().coerceAtLeast(0)
            val top = (rotatedBitmap.height * 0.05f).toInt().coerceAtLeast(0)
            val width = (rotatedBitmap.width * 0.73f).toInt().coerceAtMost(rotatedBitmap.width - left)
            val height = (rotatedBitmap.height * 0.12f).toInt().coerceAtMost(rotatedBitmap.height - top)

            val cropped = if (width > 10 && height > 10) {
                Bitmap.createBitmap(rotatedBitmap, left, top, width, height)
            } else {
                rotatedBitmap
            }
            if (cropped != rotatedBitmap) {
                rotatedBitmap.recycle()
            }

            CropResult(cropped, true)
        } catch (_: Exception) {
            CropResult(null, false)
        }
    }

    private fun isDuplicate(key: String, now: Long): Boolean {
        val iterator = recentCards.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value > cooldownMs) {
                iterator.remove()
            } else if (entry.key == key || (levenshtein(entry.key, key) <= 1 && minOf(entry.key.length, key.length) >= 6)) {
                return true
            }
        }
        return false
    }

    private fun recordCard(key: String, now: Long) {
        recentCards[key] = now
        if (recentCards.size > 30) {
            val oldestKey = recentCards.entries.first().key
            recentCards.remove(oldestKey)
        }
    }

    private fun extractTitleLine(fullText: String): String {
        return fullText.lines()
            .map { it.trim() }
            .firstOrNull { line ->
                line.length >= 3 &&
                    !line.contains("Créature", true) &&
                    !line.contains("Terrain", true) &&
                    !line.contains("Éphémère", true) &&
                    !line.contains("Rituel", true) &&
                    !line.contains("Artefact", true) &&
                    !line.contains("Enchantement", true)
            }
            .orEmpty()
    }

    private fun imageProxyToNv21(imageProxy: ImageProxy): ByteArray? {
        val yBuffer = imageProxy.planes[0].buffer
        val uBuffer = imageProxy.planes[1].buffer
        val vBuffer = imageProxy.planes[2].buffer
        val ySize = yBuffer.remaining()
        val uSize = uBuffer.remaining()
        val vSize = vBuffer.remaining()
        val nv21 = ByteArray(ySize + uSize + vSize)
        yBuffer.get(nv21, 0, ySize)
        vBuffer.get(nv21, ySize, vSize)
        uBuffer.get(nv21, ySize + vSize, uSize)
        return nv21
    }

    private fun normalizeTitle(input: String): String {
        val noDiacritics = Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
        return noDiacritics.lowercase()
            .replace("[^a-z0-9 ]".toRegex(), " ")
            .replace("\\s+".toRegex(), " ")
            .trim()
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }
}
