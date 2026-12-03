package com.example.vision

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.atomic.AtomicBoolean

data class DetectedFaceBox(
    val normalizedRect: RectF,
    val isCentered: Boolean
)

class CameraFrameAnalyzer(
    private val engine: FaceRecognitionEngine,
    private val isAutoMode: () -> Boolean,
    private val isQrEnabled: () -> Boolean,
    private val isMirrorFront: () -> Boolean,
    private val shouldCaptureLiveStream: () -> Boolean = { false },
    private val onLiveCameraBitmap: ((Bitmap) -> Unit)? = null,
    private val onFaceBoxesUpdated: (List<DetectedFaceBox>) -> Unit,
    private val onFaceReadyForRecognition: (FloatArray) -> Unit,
    private val onQrBadgeScanned: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val isProcessing = AtomicBoolean(false)
    private var stableFaceFrames = 0
    private var lastTriggerTimeMs = 0L
    private var lastStreamFrameMs = 0L

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (!isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessing.set(false)
            imageProxy.close()
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val bitmap = runCatching {
            val raw = imageProxy.toBitmap()
            val rotated = engine.rotateBitmap(raw, rotation)
            if (rotated !== raw) raw.recycle()
            rotated
        }.getOrNull()

        imageProxy.close()

        if (bitmap == null) {
            isProcessing.set(false)
            return
        }

        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val width = bitmap.width.toFloat().coerceAtLeast(1f)
        val height = bitmap.height.toFloat().coerceAtLeast(1f)

        engine.faceDetector.process(inputImage)
            .addOnSuccessListener { faces ->
                val mirror = isMirrorFront()
                val boxes = faces.map { face ->
                    val b = face.boundingBox
                    val left = if (mirror) 1f - (b.right / width) else b.left / width
                    val right = if (mirror) 1f - (b.left / width) else b.right / width
                    val top = b.top / height
                    val bottom = b.bottom / height
                    val cx = (left + right) / 2f
                    val cy = (top + bottom) / 2f
                    val centered = cx in 0.25f..0.75f && cy in 0.2f..0.8f && (right - left) >= 0.16f
                    DetectedFaceBox(
                        normalizedRect = RectF(
                            left.coerceIn(0f, 1f),
                            top.coerceIn(0f, 1f),
                            right.coerceIn(0f, 1f),
                            bottom.coerceIn(0f, 1f)
                        ),
                        isCentered = centered
                    )
                }
                onFaceBoxesUpdated(boxes)

                val now = System.currentTimeMillis()
                val streamCallback = onLiveCameraBitmap
                if (streamCallback != null && shouldCaptureLiveStream() && now - lastStreamFrameMs >= 75L) {
                    lastStreamFrameMs = now
                    runCatching {
                        val safeCopy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                        if (safeCopy != null) {
                            streamCallback(safeCopy)
                        }
                    }
                }

                val quality = engine.assessFaceQuality(faces, bitmap.width, bitmap.height)
                if (isAutoMode() && quality.status.isAcceptable && quality.face != null) {
                    stableFaceFrames++
                    if (stableFaceFrames >= 3 && now - lastTriggerTimeMs > 2800L) {
                        lastTriggerTimeMs = now
                        stableFaceFrames = 0
                        val descriptor = engine.extractFaceDescriptor(bitmap, quality.face)
                        onFaceReadyForRecognition(descriptor)
                    }
                } else {
                    stableFaceFrames = 0
                }

                if (isQrEnabled() && faces.isEmpty() && now - lastTriggerTimeMs > 2200L) {
                    engine.barcodeScanner.process(inputImage)
                        .addOnSuccessListener { barcodes ->
                            val match = barcodes.firstOrNull {
                                it.rawValue.orEmpty().startsWith("HORIZON-")
                            }
                            if (match?.rawValue != null) {
                                lastTriggerTimeMs = System.currentTimeMillis()
                                onQrBadgeScanned(match.rawValue!!)
                            }
                        }
                        .addOnCompleteListener {
                            bitmap.recycle()
                            isProcessing.set(false)
                        }
                } else {
                    bitmap.recycle()
                    isProcessing.set(false)
                }
            }
            .addOnFailureListener {
                bitmap.recycle()
                onFaceBoxesUpdated(emptyList())
                isProcessing.set(false)
            }
    }
}
