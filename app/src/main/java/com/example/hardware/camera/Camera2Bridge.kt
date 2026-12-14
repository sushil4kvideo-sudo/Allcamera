package com.example.hardware.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

data class CameraLensInfo(
    val cameraId: String,
    val label: String,
    val facing: String,
    val isUltraWide: Boolean,
    val hardwareLevel: String,
    val focalLengthsMm: List<Float>,
    val maxResolution: Size,
    val supportedExtensions: List<String>
)

class Camera2Bridge(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var mediaRecorder: MediaRecorder? = null
    private var previewSurface: Surface? = null
    private var activeVideoFile: File? = null

    fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    fun enumerateLenses(): List<CameraLensInfo> {
        val ids = runCatching { cameraManager.cameraIdList.toList() }.getOrDefault(emptyList())
        val rawInfos = ids.mapNotNull { id ->
            runCatching {
                val chars = cameraManager.getCameraCharacteristics(id)
                val facingInt = chars.get(CameraCharacteristics.LENS_FACING)
                val facing = when (facingInt) {
                    CameraCharacteristics.LENS_FACING_FRONT -> "Front"
                    CameraCharacteristics.LENS_FACING_BACK -> "Rear"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "External"
                    else -> "Unknown"
                }
                val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty()
                val hwLevel = when (chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                }
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
                val maxSize = jpegSizes.maxByOrNull { it.width * it.height } ?: Size(1280, 720)
                val extensions = probeExtensions(id)
                Triple(id, facing, focalLengths) to Triple(hwLevel, maxSize, extensions)
            }.getOrNull()
        }

        val backMinFocal = rawInfos
            .filter { it.first.second == "Rear" && it.first.third.isNotEmpty() }
            .minOfOrNull { it.first.third.min() }

        return rawInfos.map { (idFacingFocal, hwSizeExt) ->
            val (id, facing, focalLengths) = idFacingFocal
            val (hwLevel, maxSize, extensions) = hwSizeExt
            val minFocal = focalLengths.minOrNull()
            val isUltraWide = facing == "Rear" && minFocal != null && backMinFocal != null &&
                (minFocal < 2.5f || (rawInfos.count { it.first.second == "Rear" } > 1 && minFocal == backMinFocal))
            val label = buildString {
                append("$facing Camera #$id")
                if (isUltraWide) append(" (Ultra-Wide)")
                minFocal?.let { append(" • ${"%.1f".format(it)}mm") }
            }
            CameraLensInfo(
                cameraId = id,
                label = label,
                facing = facing,
                isUltraWide = isUltraWide,
                hardwareLevel = hwLevel,
                focalLengthsMm = focalLengths,
                maxResolution = maxSize,
                supportedExtensions = extensions
            )
        }
    }

    private fun probeExtensions(cameraId: String): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        return runCatching {
            val extChars = cameraManager.getCameraExtensionCharacteristics(cameraId)
            val result = mutableListOf<String>()
            val candidates = listOf(
                CameraExtensionCharacteristics.EXTENSION_AUTOMATIC to "Auto",
                CameraExtensionCharacteristics.EXTENSION_BEAUTY to "Beauty",
                CameraExtensionCharacteristics.EXTENSION_BOKEH to "Bokeh",
                CameraExtensionCharacteristics.EXTENSION_HDR to "HDR",
                CameraExtensionCharacteristics.EXTENSION_NIGHT to "Night"
            )
            candidates.forEach { (type, name) ->
                if (extChars.supportedExtensions.contains(type)) {
                    result.add(name)
                }
            }
            result
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    fun startPreview(
        cameraId: String,
        surfaceTexture: SurfaceTexture,
        onReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!hasCameraPermission()) {
            onError("CAMERA permission not granted.")
            return
        }
        stopSession()
        startBackgroundThread()

        runCatching {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val previewSize = map?.getOutputSizes(SurfaceTexture::class.java)
                ?.firstOrNull { it.width <= 1280 && it.height <= 960 }
                ?: Size(1280, 720)
            surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
            previewSurface = Surface(surfaceTexture)

            val photoSize = map?.getOutputSizes(ImageFormat.JPEG)
                ?.firstOrNull { it.width <= 1920 }
                ?: Size(1280, 720)
            imageReader = ImageReader.newInstance(photoSize.width, photoSize.height, ImageFormat.JPEG, 2)

            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        cameraDevice = device
                        createPreviewSession(onReady, onError)
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        cameraDevice = null
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        device.close()
                        cameraDevice = null
                        onError("CameraDevice error code $error")
                    }
                },
                backgroundHandler
            )
        }.onFailure {
            onError(it.message ?: "Unable to open Camera2 device.")
        }
    }

    private fun createPreviewSession(onReady: () -> Unit, onError: (String) -> Unit) {
        val device = cameraDevice ?: return
        val pSurface = previewSurface ?: return
        val readerSurface = imageReader?.surface ?: return
        val targets = listOf(pSurface, readerSurface)

        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                captureSession = session
                runCatching {
                    val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(pSurface)
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }
                    session.setRepeatingRequest(req.build(), null, backgroundHandler)
                    onReady()
                }.onFailure {
                    onError(it.message ?: "Failed to start repeating preview.")
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                onError("CameraCaptureSession configuration failed.")
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val outputConfigs = targets.map { OutputConfiguration(it) }
            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputConfigs,
                Executors.newSingleThreadExecutor(),
                callback
            )
            device.createCaptureSession(sessionConfig)
        } else {
            @Suppress("DEPRECATION")
            device.createCaptureSession(targets, callback, backgroundHandler)
        }
    }

    fun capturePhoto(outputDir: File, onSaved: (File) -> Unit, onError: (String) -> Unit) {
        val device = cameraDevice
        val session = captureSession
        val reader = imageReader
        if (device == null || session == null || reader == null) {
            onError("Start camera preview before capturing a photo.")
            return
        }
        outputDir.mkdirs()
        val photoFile = File(outputDir, "IMG_${System.currentTimeMillis()}.jpg")

        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            image.use {
                val buffer = it.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                FileOutputStream(photoFile).use { out -> out.write(bytes) }
            }
            onSaved(photoFile)
        }, backgroundHandler)

        runCatching {
            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            session.capture(req.build(), null, backgroundHandler)
        }.onFailure {
            onError(it.message ?: "Photo capture failed.")
        }
    }

    @SuppressLint("MissingPermission")
    fun startVideoRecording(
        cameraId: String,
        surfaceTexture: SurfaceTexture,
        outputDir: File,
        includeAudio: Boolean,
        onStarted: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!hasCameraPermission()) {
            onError("CAMERA permission required.")
            return
        }
        stopSession()
        startBackgroundThread()
        outputDir.mkdirs()
        val videoFile = File(outputDir, "VID_${System.currentTimeMillis()}.mp4")
        activeVideoFile = videoFile

        runCatching {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            val canRecordAudio = includeAudio && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            recorder.apply {
                if (canRecordAudio) setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(videoFile.absolutePath)
                setVideoEncodingBitRate(6_000_000)
                setVideoFrameRate(30)
                setVideoSize(1280, 720)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                if (canRecordAudio) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                }
                prepare()
            }
            mediaRecorder = recorder

            surfaceTexture.setDefaultBufferSize(1280, 720)
            previewSurface = Surface(surfaceTexture)
            val recSurface = recorder.surface

            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        cameraDevice = device
                        val targets = listOfNotNull(previewSurface, recSurface)
                        val cb = object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                captureSession = session
                                val req = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                                    targets.forEach { addTarget(it) }
                                }
                                session.setRepeatingRequest(req.build(), null, backgroundHandler)
                                recorder.start()
                                onStarted(videoFile)
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                onError("Video capture session configuration failed.")
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            device.createCaptureSession(
                                SessionConfiguration(
                                    SessionConfiguration.SESSION_REGULAR,
                                    targets.map { OutputConfiguration(it) },
                                    Executors.newSingleThreadExecutor(),
                                    cb
                                )
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            device.createCaptureSession(targets, cb, backgroundHandler)
                        }
                    }

                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        cameraDevice = null
                    }

                    override fun onError(device: CameraDevice, error: Int) {
                        device.close()
                        cameraDevice = null
                        onError("Video CameraDevice error $error")
                    }
                },
                backgroundHandler
            )
        }.onFailure {
            onError(it.message ?: "Unable to start video capture.")
        }
    }

    fun stopVideoRecording(): File? {
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        val file = activeVideoFile
        activeVideoFile = null
        return file
    }

    fun stopSession() {
        runCatching { stopVideoRecording() }
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { previewSurface?.release() }
        previewSurface = null
        stopBackgroundThread()
    }

    private fun startBackgroundThread() {
        if (backgroundThread == null) {
            backgroundThread = HandlerThread("DroidSpaceCamera2").apply { start() }
            backgroundHandler = Handler(backgroundThread!!.looper)
        }
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        runCatching { backgroundThread?.join(300) }
        backgroundThread = null
        backgroundHandler = null
    }
}
