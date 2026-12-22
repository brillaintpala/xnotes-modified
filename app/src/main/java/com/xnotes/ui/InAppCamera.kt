package com.xnotes.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.media.ImageReader
import android.media.MediaActionSound
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xnotes.ui.icons.XnotesIcons
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * The app's own camera, replacing the hand-off to whatever camera app the device carries. The
 * capture path is a Kotlin port of Open Camera's Camera2 handling (Mark Harman, GPL-3.0,
 * https://sourceforge.net/p/opencamera/code/ — see assets/licenses/opencamera.txt): the JPEG
 * reader stands beside the preview surface, stills shoot with continuous-picture autofocus, and the
 * JPEG's rotation comes from the sensor's orientation and the lens' facing. What stays ours is the
 * chrome: a shutter, a flash toggle, and tap-to-focus over a full-screen preview.
 */
@Composable
internal fun InAppCameraView(
    onCaptured: (Bitmap) -> Unit,
    onUnavailable: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var opening by remember { mutableStateOf(true) }
    var flashOn by remember { mutableStateOf(false) }
    val flashToggle = remember { mutableStateOf<(() -> Unit)?>(null) }

    val controller = remember {
        Camera2Capture(
            context = context,
            onCaptured = onCaptured,
            onPreview = { opening = false },
            onUnavailable = onUnavailable,
        )
    }
    DisposableEffect(Unit) {
        onDispose { controller.close() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // The preview fills the screen and crops to fit, as every phone camera does.
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    controller.start(this)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        controller.focusAt(
                            offset.x / size.width.toFloat(),
                            offset.y / size.height.toFloat(),
                        )
                    }
                },
        )

        if (opening) {
            Text(
                "Opening camera…",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Bottom bar: flash, shutter, close.
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = 34.dp, start = 28.dp, end = 28.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable {
                        flashOn = !flashOn
                        controller.setFlash(flashOn)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    XnotesIcons.image,
                    contentDescription = if (flashOn) "Flash on" else "Flash off",
                    tint = if (flashOn) Color(0xFFFFC844) else Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(22.dp),
                )
            }
            Box(
                Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(enabled = !opening) { controller.capture() },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEFEFEF)),
                )
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable { onCancel() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    XnotesIcons.close,
                    contentDescription = "Close",
                    tint = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/**
 * One camera's life: open on [textureView], preview into it, and hand a rotated bitmap back for
 * every capture. All camera calls run on its own background thread, and [close] drops everything
 * when the screen goes away.
 */
@SuppressLint("MissingPermission") // the caller has checked the CAMERA permission before this starts
private class Camera2Capture(
    private val context: Context,
    private val onCaptured: (Bitmap) -> Unit,
    private val onPreview: () -> Unit,
    private val onUnavailable: () -> Unit,
) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val cameraOpen = Semaphore(1)
    private var texture: SurfaceTexture? = null
    private var previewSize: Size? = null
    private var jpegSize: Size? = null
    private var sensorOrientation = 90
    private var facingFront = false
    private var flashOn = false
    private var flashAvailable = false
    private var capturing = false
    private var closed = false
    private val shutterSound = MediaActionSound()

    fun start(textureView: TextureView) {
        val t = HandlerThread("xnotes-camera").also { it.start() }
        thread = t
        handler = Handler(t.looper)
        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                texture = st
                openCamera(textureView, w, h)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                configureTransform(textureView, w, h)
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    /** The screen's rotation as degrees, and as Surface.ROTATION_* for the preview transform. */
    private fun displayRotation(): Int {
        val display = if (android.os.Build.VERSION.SDK_INT >= 30) {
            context.display
        } else {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay
        }
        return display?.rotation ?: 0
    }

    private fun displayDegrees(): Int = displayRotation() * 90

    /** Open Camera's getJpegRotation: the sensor's posture, righted for the way the screen is held. */
    private fun jpegRotation(): Int =
        if (facingFront) (sensorOrientation + displayDegrees()) % 360
        else (sensorOrientation - displayDegrees() + 360) % 360

    private fun openCamera(textureView: TextureView, viewW: Int, viewH: Int) {
        val ids = runCatching { manager.cameraIdList }.getOrNull()
        if (ids.isNullOrEmpty()) {
            onUnavailable()
            return
        }
        val chosen = ids.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.first()
        val chars = runCatching { manager.getCameraCharacteristics(chosen) }.getOrNull()
        val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        if (chars == null || map == null) {
            onUnavailable()
            return
        }
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        flashAvailable = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        facingFront = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT

        val textureSizes = map.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        val jpegSizes = map.getOutputSizes(ImageFormat.JPEG).orEmpty()
        if (textureSizes.isEmpty() || jpegSizes.isEmpty()) {
            onUnavailable()
            return
        }
        previewSize = choosePreviewSize(textureSizes, viewW, viewH)
        jpegSize = jpegSizes.maxByOrNull { it.width.toLong() * it.height } ?: jpegSizes[0]
        texture?.setDefaultBufferSize(previewSize!!.width, previewSize!!.height)
        reader = ImageReader.newInstance(jpegSize!!.width, jpegSize!!.height, ImageFormat.JPEG, 2).also { r ->
            r.setOnImageAvailableListener({ rr ->
                val img = rr.acquireNextImage() ?: return@setOnImageAvailableListener
                val rotation = jpegRotation()
                try {
                    val buffer = img.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (raw != null) {
                        val done =
                            if (rotation == 0) raw
                            else Bitmap.createBitmap(
                                raw, 0, 0, raw.width, raw.height,
                                Matrix().apply { postRotate(rotation.toFloat()) },
                                true,
                            )
                        onCaptured(done)
                    }
                } finally {
                    img.close()
                    capturing = false
                }
            }, handler)
        }

        if (!cameraOpen.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
            onUnavailable()
            return
        }
        try {
            manager.openCamera(chosen, object : CameraDevice.StateCallback() {
                override fun onOpened(dev: CameraDevice) {
                    cameraOpen.release()
                    camera = dev
                    startPreview(textureView)
                }

                override fun onDisconnected(dev: CameraDevice) {
                    cameraOpen.release()
                    dev.close()
                    camera = null
                    if (!closed) onUnavailable()
                }

                override fun onError(dev: CameraDevice, error: Int) {
                    cameraOpen.release()
                    dev.close()
                    camera = null
                    if (!closed) onUnavailable()
                }
            }, handler)
        } catch (_: CameraAccessException) {
            cameraOpen.release()
            onUnavailable()
        } catch (_: SecurityException) {
            cameraOpen.release()
            onUnavailable()
        }
    }

    private fun startPreview(textureView: TextureView) {
        val dev = camera ?: return
        val st = texture ?: return
        val size = previewSize ?: return
        st.setDefaultBufferSize(size.width, size.height)
        val previewSurface = Surface(st)
        val readerSurface = reader?.surface ?: return
        try {
            dev.createCaptureSession(
                listOf(previewSurface, readerSurface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (camera == null || closed) {
                            s.close()
                            return
                        }
                        session = s
                        val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        builder.addTarget(previewSurface)
                        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        applyAe(builder)
                        try {
                            s.setRepeatingRequest(builder.build(), null, handler)
                            configureTransform(textureView, textureView.width, textureView.height)
                            onPreview()
                        } catch (_: CameraAccessException) {
                            onUnavailable()
                        }
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        onUnavailable()
                    }
                },
                handler,
            )
        } catch (_: CameraAccessException) {
            onUnavailable()
        } catch (_: IllegalStateException) {
            onUnavailable()
        }
    }

    private fun aeMode(): Int =
        if (flashOn) CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
        else CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH

    /** Auto flash where the camera has one; plain auto exposure where it does not. */
    private fun applyAe(builder: CaptureRequest.Builder) {
        if (flashAvailable) builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode())
    }

    fun setFlash(on: Boolean) {
        flashOn = on
        if (!flashAvailable) return
        val s = session ?: return
        val dev = camera ?: return
        val st = texture ?: return
        try {
            val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(Surface(st))
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            applyAe(builder)
            s.setRepeatingRequest(builder.build(), null, handler)
        } catch (_: Exception) {
            // Some cameras reject some AE modes; the preview simply keeps the mode it had.
        }
    }

    /** Tap-to-focus: one metering square where the finger was, autofocused, then continuous again. */
    fun focusAt(nx: Float, ny: Float) {
        val dev = camera ?: return
        val s = session ?: return
        val chars = runCatching { manager.getCameraCharacteristics(dev.id) }.getOrNull() ?: return
        val array = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val focus = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        if (focus <= 0) return
        val sideW = (array.width() * 0.14f).toInt()
        val sideH = (array.height() * 0.14f).toInt()
        val cx = array.left + (array.width() * nx).toInt()
        val cy = array.top + (array.height() * ny).toInt()
        val rect = Rect(
            (cx - sideW / 2).coerceIn(array.left, array.right - sideW),
            (cy - sideH / 2).coerceIn(array.top, array.bottom - sideH),
            (cx + sideW / 2).coerceIn(array.left + sideW, array.right),
            (cy + sideH / 2).coerceIn(array.top + sideH, array.bottom),
        )
        try {
            val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(Surface(texture ?: return))
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(MeteringRectangle(rect, 1000)))
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(MeteringRectangle(rect, 1000)))
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            s.capture(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult,
                    ) {
                        setFlash(flashOn) // drops the trigger and returns to continuous focus
                    }
                },
                handler,
            )
        } catch (_: Exception) {
            // A refused focus change changes nothing; the preview keeps focusing as it was.
        }
    }

    fun capture() {
        val dev = camera ?: return
        val s = session ?: return
        val surface = reader?.surface ?: return
        if (capturing) return
        capturing = true
        try {
            val builder = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            builder.addTarget(surface)
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            applyAe(builder)
            builder.set(CaptureRequest.JPEG_ORIENTATION, jpegRotation())
            runCatching { shutterSound.play(MediaActionSound.SHUTTER_CLICK) }
            s.capture(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure,
                    ) {
                        capturing = false
                    }
                },
                handler,
            )
        } catch (_: Exception) {
            capturing = false
        }
    }

    /** The preview size to draw: nearest the view's shape, at least 720p where one fits. */
    private fun choosePreviewSize(sizes: Array<out Size>, viewW: Int, viewH: Int): Size {
        if (viewW == 0 || viewH == 0) return sizes[0]
        val viewAspect = viewW.toDouble() / viewH
        val near = sizes.filter { abs(it.width.toDouble() / it.height - viewAspect) < 0.05 }
            .ifEmpty { sizes.sortedBy { abs(it.width.toDouble() / it.height - viewAspect) } }
        val hd = near.filter { (it.width >= 1280 && it.height >= 720) || (it.width >= 720 && it.height >= 1280) }
        return hd.minByOrNull { it.width.toLong() * it.height }
            ?: near.minByOrNull { abs(it.width.toLong() * it.height - 1280L * 720) }
            ?: sizes[0]
    }

    /** Open Camera's preview fit: crop to fill the view from the chosen buffer size. */
    private fun configureTransform(view: TextureView, viewW: Int, viewH: Int) {
        val size = previewSize ?: return
        if (viewW == 0 || viewH == 0) return
        val rotation = displayRotation() // Surface.ROTATION_*: 0..3
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
        val cx = viewRect.centerX()
        val cy = viewRect.centerY()
        if (rotation == 1 || rotation == 3) {
            val bufferRect = RectF(0f, 0f, size.height.toFloat(), size.width.toFloat())
            bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = max(viewH.toFloat() / size.height, viewW.toFloat() / size.width)
            matrix.postScale(scale, scale, cx, cy)
            matrix.postRotate(90f * (rotation - 2), cx, cy)
        } else if (rotation == 2) {
            matrix.postRotate(180f, cx, cy)
        }
        view.setTransform(matrix)
    }

    fun close() {
        closed = true
        val h = handler
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
        try {
            camera?.close()
        } catch (_: Exception) {
        }
        camera = null
        reader?.close()
        reader = null
        if (h != null) {
            runCatching { cameraOpen.tryAcquire(2500, TimeUnit.MILLISECONDS) }
            cameraOpen.release()
        }
        runCatching { shutterSound.release() }
        thread?.quitSafely()
        thread = null
        handler = null
    }
}
