package local.lpssend

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.util.Size
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader

/**
 * The built-in QR code scanner: the camera preview, and every frame read by ZXing (all the QR codes of the frame,
 * so the Wi-Fi and the LPS Send QR codes side by side on the screen of Live Photo Show Basic are read together).
 * Returns the texts of the useful QR codes found ([EXTRA_TEXTS]); nothing is recorded or kept.
 */
class ScanActivity : Activity() {
    companion object {
        const val EXTRA_TEXTS = "local.lpssend.QR_TEXTS"
        const val EXTRA_WANT = "local.lpssend.QR_WANT"        // "wifi" or "send": finish as soon as that one is read; none: both
        private const val COLLECT_MS = 1500L     // after the first useful QR code: a moment more to read the other one too
    }

    private lateinit var texture: TextureView
    private lateinit var hint: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var camThread: HandlerThread? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var size: Size? = null
    private val found = LinkedHashSet<String>()            // texts of the useful QR codes read so far
    @Volatile private var finishing = false
    private var collecting = false
    private val qr = QRCodeMultiReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8")
    private var asked = false
    private val want: String? get() = intent.getStringExtra(EXTRA_WANT)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        texture = TextureView(this)
        frame.addView(texture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 0, 0, 0))
            setPadding(pad, pad, pad, pad)
        }
        hint = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
            text = when (want) {
                "wifi" -> "Point the camera at the blue Wi-Fi QR code on the screen of Live Photo Show Basic."
                "send" -> "Point the camera at the green LPS Send QR code on the screen of Live Photo Show Basic."
                else -> "Point the camera at the screen of Live Photo Show Basic: the blue Wi-Fi and the green LPS Send QR codes " +
                    "(together, or one at a time)."
            }
        }
        bottom.addView(hint)
        bottom.addView(Button(this).apply {
            text = "Cancel"
            isAllCaps = false
            setOnClickListener { finish() }
        })
        frame.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(frame)
        title = "Scan QR codes"
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!asked) { asked = true; requestPermissions(arrayOf(Manifest.permission.CAMERA), 1) }
            return
        }
        start()
    }

    override fun onPause() {
        stop()
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) { start(); return }
        AlertDialog.Builder(this).setTitle("The camera is needed to scan")
            .setMessage("Live Photo Show Send uses the camera only to read the QR codes, nothing is recorded. " +
                "Allow it in the app's settings (Permissions, Camera), or write the settings by hand with Settings.")
            .setPositiveButton("App settings") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                finish()
            }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    // ---- camera

    private fun start() {
        if (camThread != null) return
        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = try {
            manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: manager.cameraIdList.firstOrNull()
        } catch (e: Exception) { null }
        if (id == null) { fail("No camera found."); return }
        val chars = manager.getCameraCharacteristics(id)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: run { fail("The camera cannot be used."); return }
        val previewSizes = map.getOutputSizes(SurfaceTexture::class.java)?.toSet().orEmpty()
        // big enough for a QR code across the room, small enough to read many frames a second
        val s = map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
            .filter { it in previewSizes && it.width * it.height <= 1600 * 1200 && it.width >= it.height }
            .maxByOrNull { it.width * it.height } ?: run { fail("The camera cannot be used."); return }
        size = s
        val t = HandlerThread("scan").also { it.start() }
        camThread = t
        val handler = Handler(t.looper)
        val r = ImageReader.newInstance(s.width, s.height, ImageFormat.YUV_420_888, 2)
        reader = r
        r.setOnImageAvailableListener({ decode(it) }, handler)
        fitPreview(s)
        if (texture.isAvailable) open(manager, id, handler)
        else texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { if (camThread === t) open(manager, id, handler) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) { }
        }
    }

    /** The activity is portrait only: the camera image is turned upright, so the preview is height x width. */
    private fun fitPreview(s: Size) {
        val parent = texture.parent as ViewGroup
        parent.post {
            val w = parent.width
            val h = parent.height
            if (w <= 0 || h <= 0) return@post
            val ratio = s.width.toFloat() / s.height        // > 1: the upright preview is taller than wide
            var pw = w
            var ph = (w * ratio).toInt()
            if (ph > h) { ph = h; pw = (h / ratio).toInt() }
            texture.layoutParams = FrameLayout.LayoutParams(pw, ph, Gravity.CENTER)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")   // checked in onResume
    private fun open(manager: CameraManager, id: String, handler: Handler) {
        val s = size ?: return
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (camThread == null || isFinishing) { device.close(); return }
                    camera = device
                    preview(device, s, handler)
                }
                override fun onDisconnected(device: CameraDevice) { device.close(); if (camera === device) camera = null }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (camera === device) camera = null
                    ui.post { fail("The camera is busy or not available (error $error). Close the other camera app and try again.") }
                }
            }, handler)
        } catch (e: Exception) {
            fail("The camera cannot be opened: $e")
        }
    }

    @Suppress("DEPRECATION")   // createCaptureSession(List): the simple form, on every Android version of this app
    private fun preview(device: CameraDevice, s: Size, handler: Handler) {
        val st = texture.surfaceTexture ?: return
        st.setDefaultBufferSize(s.width, s.height)
        val view = Surface(st)
        val frames = reader?.surface ?: return
        try {
            device.createCaptureSession(listOf(view, frames), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(cs: CameraCaptureSession) {
                    if (camera !== device) { cs.close(); return }
                    session = cs
                    val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(view)
                        addTarget(frames)
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                    }
                    try { cs.setRepeatingRequest(req.build(), null, handler) } catch (_: Exception) { }
                }
                override fun onConfigureFailed(cs: CameraCaptureSession) { ui.post { fail("The camera cannot show the preview.") } }
            }, handler)
        } catch (e: Exception) {
            fail("The camera cannot be started: $e")
        }
    }

    private fun stop() {
        try { session?.close() } catch (_: Exception) { }
        session = null
        try { camera?.close() } catch (_: Exception) { }
        camera = null
        camThread?.quitSafely()
        camThread = null
        try { reader?.close() } catch (_: Exception) { }
        reader = null
    }

    private fun fail(text: String) {
        if (isFinishing) return
        stop()
        AlertDialog.Builder(this).setTitle("Cannot scan").setMessage(text)
            .setPositiveButton("OK") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
    }

    // ---- reading the QR codes (camera thread; a slow frame makes the reader drop the frames in between)

    private fun decode(r: ImageReader) {
        val image = try { r.acquireLatestImage() } catch (e: Exception) { null } ?: return
        val w = image.width
        val h = image.height
        val data: ByteArray
        try {
            val plane = image.planes[0]            // Y: the brightness, all ZXing needs
            val buf = plane.buffer
            val row = plane.rowStride
            data = ByteArray(w * h)
            if (row == w && plane.pixelStride == 1) buf.get(data, 0, minOf(data.size, buf.remaining()))
            else for (y in 0 until h) { buf.position(y * row); buf.get(data, y * w, minOf(w, buf.remaining())) }
        } catch (e: Exception) {
            return
        } finally {
            image.close()
        }
        if (finishing) return
        val texts = try {
            qr.decodeMultiple(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false))), hints).map { it.text }
        } catch (e: ReaderException) {
            return
        } catch (e: Exception) {
            return
        }
        val infos = texts.map { QrInfo.parse(it) }
        val useful = texts.filterIndexed { i, _ -> infos[i] is QrInfo.Wifi || infos[i] is QrInfo.Server }
        if (useful.isEmpty()) {
            val msg = when {
                infos.any { it is QrInfo.Settings } -> "This is the orange Settings QR code (the web page of Live Photo Show Basic). " +
                    "Scan the blue Wi-Fi and the green LPS Send QR codes."
                else -> "This QR code is not a Wi-Fi or an LPS Send QR code of Live Photo Show Basic."
            }
            ui.post { if (!finishing) hint.text = msg }
            return
        }
        val list = synchronized(found) {
            val before = found.size
            found.addAll(useful)
            if (found.size == before) return
            ArrayList(found)
        }
        val all = list.map { QrInfo.parse(it) }
        val wifi = all.any { it is QrInfo.Wifi }
        val server = all.any { it is QrInfo.Server }
        ui.post {
            if (finishing) return@post
            texture.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
            hint.text = (if (wifi) "Wi-Fi: read. " else "") + (if (server) "LPS Send: read. " else "") +
                (if (want != null || (wifi && server)) "" else "Hold on for the ${if (wifi) "green LPS Send" else "blue Wi-Fi"} QR code too, if it is there...")
            val enough = when (want) { "wifi" -> wifi; "send" -> server; else -> wifi && server }
            if (enough) done(list)
            else if (want == null && !collecting) { collecting = true; ui.postDelayed({ done(ArrayList(synchronized(found) { found.toList() })) }, COLLECT_MS) }
        }
    }

    private fun done(texts: ArrayList<String>) {
        if (finishing) return
        finishing = true
        setResult(RESULT_OK, Intent().putStringArrayListExtra(EXTRA_TEXTS, texts))
        finish()
    }
}
