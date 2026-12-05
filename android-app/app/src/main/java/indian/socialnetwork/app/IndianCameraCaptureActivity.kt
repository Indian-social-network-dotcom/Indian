package indian.socialnetwork.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Accessible camera screen used for voice-triggered photo and video capture.
 * Photos are captured automatically; videos start automatically and can be
 * stopped with the accessible button or the Assistant voice command.
 */
class IndianCameraCaptureActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var statusView: TextView
    private lateinit var stopButton: Button
    private lateinit var doneButton: Button
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private lateinit var cameraExecutor: ExecutorService
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isVideoMode = false
    private var finishedCapture = false
    private var receiverRegistered = false

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_STOP_VIDEO) stopVideoRecording()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isVideoMode = intent.getBooleanExtra(EXTRA_VIDEO_MODE, false)
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildAccessibleCameraUi()
        registerStopReceiver()
        requestRequiredPermissions()
    }

    private fun buildAccessibleCameraUi() {
        previewView = PreviewView(this).apply {
            contentDescription = "कैमरा preview"
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        statusView = TextView(this).apply {
            text = if (isVideoMode) "वीडियो रिकॉर्डिंग तैयार हो रही है।" else "फोटो लेने के लिए कैमरा तैयार हो रहा है।"
            textSize = 18f
            setPadding(20, 18, 20, 18)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        stopButton = Button(this).apply {
            text = "वीडियो रिकॉर्डिंग बंद करें"
            contentDescription = "वीडियो रिकॉर्डिंग बंद करें"
            setOnClickListener { stopVideoRecording() }
            visibility = if (isVideoMode) android.view.View.VISIBLE else android.view.View.GONE
        }
        doneButton = Button(this).apply {
            text = "कैमरा बंद करें"
            contentDescription = "कैमरा बंद करें"
            visibility = android.view.View.GONE
            setOnClickListener { finish() }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101827.toInt())
            addView(previewView)
            addView(statusView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(stopButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(doneButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        setContentView(root)
    }

    private fun requestRequiredPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (isVideoMode &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQUEST_CAPTURE_PERMISSIONS)
        } else {
            startCamera()
        }
    }

    private fun registerStopReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(ACTION_STOP_VIDEO)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stopReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(stopReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun startCamera() {
        updateStatus(if (isVideoMode) "कैमरा शुरू हो रहा है। वीडियो अपने आप रिकॉर्ड होगा।" else "कैमरा शुरू हो रहा है। फोटो अपने आप ली जाएगी।")
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val selector = CameraSelector.DEFAULT_BACK_CAMERA
                val image = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                imageCapture = image
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.HD))
                    .build()
                val video = VideoCapture.withOutput(recorder)
                videoCapture = video
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview, image, video)

                if (isVideoMode) {
                    startVideoRecording()
                } else {
                    mainHandler.postDelayed({ takePhotoAutomatically() }, 1200)
                }
            } catch (_: Exception) {
                updateStatus("कैमरा शुरू नहीं हो सका। Camera permission और फोन का camera जाँचें।")
                Toast.makeText(this, "कैमरा शुरू नहीं हो सका।", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhotoAutomatically() {
        if (finishedCapture) return
        val capture = imageCapture ?: run {
            updateStatus("फोटो कैमरा तैयार नहीं है।")
            finish()
            return
        }
        updateStatus("अब फोटो खींची जा रही है।")
        val file = File(cacheDir, "indian_photo_${System.currentTimeMillis()}.jpg")
        val output = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(output, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                val saved = saveToGallery(file, isImage = true)
                mainHandler.post {
                    finishedCapture = true
                    if (saved != null) updateStatus("फोटो खींचकर Gallery के Pictures/Indian फ़ोल्डर में सेव कर दी गई है। कैमरा बंद करने के लिए बटन दबाएँ।")
                    else updateStatus("फोटो खींची गई, लेकिन Gallery में सेव नहीं हो सकी। कैमरा बंद करने के लिए बटन दबाएँ।")
                    doneButton.visibility = android.view.View.VISIBLE
                }
            }

            override fun onError(exception: ImageCaptureException) {
                mainHandler.post {
                    updateStatus("फोटो नहीं ली जा सकी। दोबारा कोशिश करें या कैमरा बंद करें।")
                    doneButton.visibility = android.view.View.VISIBLE
                }
            }
        })
    }

    private fun startVideoRecording() {
        val capture = videoCapture ?: run {
            updateStatus("वीडियो कैमरा तैयार नहीं है।")
            finish()
            return
        }
        val file = File(cacheDir, "indian_video_${System.currentTimeMillis()}.mp4")
        val options = androidx.camera.video.FileOutputOptions.Builder(file).build()
        var pending = capture.output.prepareRecording(this, options)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            try {
                pending = pending.withAudioEnabled()
            } catch (_: Exception) {
                // Continue with silent video if audio capture is unavailable.
            }
        }
        activeRecording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> updateStatus("वीडियो रिकॉर्डिंग चालू है। रोकने के लिए Stop video बोलें या नीचे बटन दबाएँ।")
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    if (event.error == VideoRecordEvent.Finalize.ERROR_NONE) {
                        val saved = saveToGallery(file, isImage = false)
                        updateStatus(if (saved != null) "वीडियो Movies/Indian फ़ोल्डर में सेव हो गया है। कैमरा बंद करने के लिए बटन दबाएँ।" else "वीडियो रिकॉर्ड हुआ, लेकिन Gallery में सेव नहीं हो सका। कैमरा बंद करने के लिए बटन दबाएँ।")
                    } else {
                        updateStatus("वीडियो रिकॉर्डिंग पूरी नहीं हो सकी। कैमरा बंद करने के लिए बटन दबाएँ।")
                    }
                    stopButton.visibility = android.view.View.GONE
                    doneButton.visibility = android.view.View.VISIBLE
                }
            }
        }
        mainHandler.postDelayed({
            if (activeRecording != null) {
                updateStatus("एक मिनट पूरा हुआ। वीडियो सेव किया जा रहा है।")
                stopVideoRecording()
            }
        }, MAX_VIDEO_DURATION_MS)
    }

    private fun stopVideoRecording() {
        val recording = activeRecording
        if (recording == null) {
            if (isVideoMode && !finishedCapture) updateStatus("वीडियो रिकॉर्डिंग अभी शुरू नहीं हुई है।")
            return
        }
        finishedCapture = true
        updateStatus("वीडियो रिकॉर्डिंग बंद करके सेव कर रहा हूँ।")
        recording.stop()
    }

    private fun saveToGallery(file: File, isImage: Boolean): Uri? {
        if (!file.exists() || file.length() <= 0L) return null
        val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val folder = if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES
        val mime = if (isImage) "image/jpeg" else "video/mp4"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Indian")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(collection, values) ?: return null
        return try {
            contentResolver.openOutputStream(uri)?.use { output ->
                FileInputStream(file).use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Unable to open media output")
            if (Build.VERSION.SDK_INT >= 29) {
                val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(uri, ready, null, null)
            }
            file.delete()
            uri
        } catch (_: Exception) {
            try { contentResolver.delete(uri, null, null) } catch (_: Exception) { }
            null
        }
    }

    private fun updateStatus(message: String) {
        runOnUiThread {
            statusView.text = message
            statusView.contentDescription = message
            statusView.announceForAccessibility(message)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAPTURE_PERMISSIONS) {
            val cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            if (cameraGranted) startCamera()
            else {
                updateStatus("Camera permission नहीं मिली। फोटो या वीडियो नहीं लिया जा सकता।")
                finish()
            }
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            try { unregisterReceiver(stopReceiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        if (activeRecording != null) {
            try { activeRecording?.stop() } catch (_: Exception) { }
            activeRecording = null
        }
        mainHandler.removeCallbacksAndMessages(null)
        cameraProvider?.unbindAll()
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_VIDEO_MODE = "indian.camera.VIDEO_MODE"
        const val ACTION_STOP_VIDEO = "indian.socialnetwork.app.STOP_ASSISTANT_VIDEO"
        private const val REQUEST_CAPTURE_PERMISSIONS = 8201
        private const val MAX_VIDEO_DURATION_MS = 60_000L
    }
}
