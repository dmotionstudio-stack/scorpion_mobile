package tech.scorpionai.phone

import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executors

/**
 * Face tracking: the front camera, looked at by the phone's own face detector (ML Kit, with its model inside the app). Pictures are analysed
 * on the phone, one after the other, and thrown away: nothing is stored or sent. [onFace] gets the main face of each picture, or null when
 * there is none. The camera is only used between [start] and [stop] (the app stops it when it is left).
 */
class FaceTrack(private val activity: ComponentActivity, private val onFace: (Face?) -> Unit) {
    /** Where the main face is: [x] and [y] from -1 to 1 the way the orb wants a gaze (see setGaze), how much it smiles (0 to 1), and how many faces there are. */
    data class Face(val x: Float, val y: Float, val smile: Float, val count: Int)

    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var detector: FaceDetector? = null

    @Volatile
    var running = false
        private set

    fun start() {
        if (running) return
        running = true
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL) // for the smile
            .setMinFaceSize(0.15f)
            .build()
        val det = FaceDetection.getClient(options)
        detector = det
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            if (!running) return@addListener
            val p = try {
                future.get()
            } catch (_: Exception) {
                running = false
                return@addListener
            }
            provider = p
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor) { proxy -> analyze(det, proxy) }
            try {
                p.unbindAll()
                p.bindToLifecycle(activity, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (_: Exception) {
                running = false
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    private fun analyze(det: FaceDetector, proxy: ImageProxy) {
        val media = proxy.image
        if (media == null) {
            proxy.close()
            return
        }
        val rotation = proxy.imageInfo.rotationDegrees
        val w = (if (rotation % 180 == 0) proxy.width else proxy.height).toFloat()
        val h = (if (rotation % 180 == 0) proxy.height else proxy.width).toFloat()
        val image = InputImage.fromMediaImage(media, rotation)
        det.process(image)
            .addOnSuccessListener { faces ->
                val main = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                if (main == null) {
                    onFace(null)
                } else {
                    val box = main.boundingBox
                    // The same way the desktop app does it: the picture is not mirrored, so left and right are swapped.
                    val x = -((box.centerX() / w) * 2f - 1f)
                    val y = (box.centerY() / h) * 2f - 1f
                    onFace(Face(x.coerceIn(-1f, 1f), y.coerceIn(-1f, 1f), main.smilingProbability ?: 0f, faces.size))
                }
            }
            .addOnCompleteListener { proxy.close() }
    }

    fun stop() {
        running = false
        try {
            provider?.unbindAll()
        } catch (_: Exception) { /* the camera is already let go of */ }
        detector?.close()
        detector = null
    }
}
