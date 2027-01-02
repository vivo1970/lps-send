package local.lpssend

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The newest photo of one MediaStore folder (DCIM/Camera). Android hides the files that are still being written.
 *  Before Android 10 there is no RELATIVE_PATH column: there the folder comes from the file path (DATA). */
class MediaLibrary(private val resolver: ContentResolver, private val cfg: Config) : PhotoLibrary {
    private val collection: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    /** The newest file of the folder when its type is not in extensions (for example .heic), else null. */
    @Volatile var otherType: String? = null
        private set

    @Suppress("DEPRECATION")
    override fun newest(): Photo? {
        val legacy = Build.VERSION.SDK_INT < 29                  // before Android 10: the file path instead of RELATIVE_PATH
        val root = if (legacy) Environment.getExternalStorageDirectory().absolutePath.trimEnd('/') else ""
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATA)
        val cursor = (if (legacy) resolver.query(collection, projection, "${MediaStore.MediaColumns.DATA} LIKE ? ESCAPE '\\'",
                arrayOf(escapeLike("$root/${cfg.relativePath}") + "%"), "${MediaStore.MediaColumns._ID} DESC")
            else resolver.query(collection, projection, "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(cfg.relativePath),
                "${MediaStore.MediaColumns._ID} DESC")) ?: throw IOException("the media library is not available")
        cursor.use {
            var rows = 0
            var other: String? = null
            while (it.moveToNext() && rows < 50) {
                if (legacy && Config.relativePathOf(it.getString(3) ?: "", root) != cfg.relativePath) continue   // not in a sub-folder
                rows++
                val name = it.getString(1) ?: continue
                if (SendLoop.hasExtension(name, cfg.extensions)) { otherType = other; return Photo(it.getLong(0), name, it.getLong(2)) }
                if (rows == 1) other = name
            }
            otherType = other
        }
        return null
    }

    private fun escapeLike(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    override fun read(p: Photo): ByteArray {
        val uri = ContentUris.withAppendedId(collection, p.id)
        val stream = resolver.openInputStream(uri) ?: throw IOException("cannot open ${p.name}")
        return stream.use { it.readBytes() }
    }
}

/** What the screen and the notification show; written by the service, read by MainActivity. */
object SendState {
    @Volatile var running = false
    @Volatile var target = ""               // "192.168.50.1:21"
    @Volatile var network = ""              // "Wi-Fi LPS network", "hotspot or default network"
    @Volatile var lastSent = ""             // "20261228_153012.jpg at 15:30:13 (3.2 MB, 0.6 s)"
    @Volatile var problem = ""
    @Volatile var sentCount = 0
}

/**
 * Foreground service: watches the camera folder and sends the newest photo (SendLoop) on its own thread.
 * Woken by MediaStore changes, and every few seconds as a safety net (some phones delay the change signal).
 */
class SendService : Service() {
    companion object {
        const val ACTION_START = "local.lpssend.START"
        const val ACTION_STOP = "local.lpssend.STOP"
        const val ACTION_SEND_NOW = "local.lpssend.SEND_NOW"
        const val ACTION_RELOAD = "local.lpssend.RELOAD"
        private const val CHANNEL = "send"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "LPS-Send"
        private const val POLL_MS = 5_000L
        private const val RETRY_MS = 3_000L
        private const val NOT_READY_MS = 300L

        fun configFile(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, Config.FILE_NAME)

        fun send(context: Context, action: String) {
            val i = Intent(context, SendService::class.java).setAction(action)
            if (action == ACTION_STOP || Build.VERSION.SDK_INT < 26) context.startService(i) else context.startForegroundService(i)
        }
    }

    private enum class Signal { CHANGE, FORCE, STOP }

    /**
     * One run of the sending with its own settings, signals and stop flag: a run that is still finishing an upload
     * after Stop never mixes with the next one.
     */
    private class Run(val cfg: Config) {
        val signals = LinkedBlockingQueue<Signal>()
        @Volatile var stopped = false
        var thread: Thread? = null
    }

    private var current: Run? = null
    private var observerThread: HandlerThread? = null
    private var observer: ContentObserver? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopAll(); stopSelf(); return START_NOT_STICKY }
            ACTION_SEND_NOW -> { startAll(); current?.signals?.offer(Signal.FORCE) }
            ACTION_RELOAD -> { stopAll(); startAll() }   // new settings
            else -> startAll()                     // ACTION_START, or null after a restart by the system
        }
        return START_STICKY
    }

    private fun startAll() {
        goForeground()
        SettingsServer.ensure(this)                    // the settings page from a computer also while sending in the background
        if (current != null) return
        val errors = ArrayList<String>()
        val cfg = try { Config.parse(configFile(this).readText(), errors) } catch (e: Exception) { Config() }
        if (errors.isNotEmpty()) {
            SendState.problem = "The settings have errors: open Settings."
            stopSelf()
            return
        }
        SendState.running = true
        SendState.target = "${cfg.address}:${cfg.port}"
        SendState.problem = ""
        val run = Run(cfg)
        current = run
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LPSSend:upload")
            .apply { setReferenceCounted(false) }
        val t = HandlerThread("LPS-Send-observer").apply { start() }
        observerThread = t
        val o = object : ContentObserver(Handler(t.looper)) {
            override fun onChange(selfChange: Boolean) { run.signals.offer(Signal.CHANGE) }
        }
        observer = o
        contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, o)
        run.thread = Thread({ send(run) }, "LPS-Send").apply { start() }
        Log.i(TAG, "Started: ${cfg.relativePath} -> ${SendState.target}")
    }

    private fun stopAll() {
        if (current == null && observer == null) return
        observer?.let { contentResolver.unregisterContentObserver(it) }
        observer = null
        observerThread?.quitSafely()
        observerThread = null
        current?.let { it.stopped = true; it.signals.offer(Signal.STOP); it.thread?.join(2_000) }
        current = null
        wakeLock?.let { if (it.isHeld) it.release() }
        SendState.running = false
        Log.i(TAG, "Stopped")
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    private fun send(run: Run) {
        val cfg = run.cfg
        val signals = run.signals
        val library = MediaLibrary(contentResolver, cfg)
        val loop = SendLoop(library, { name, data -> upload(cfg, name, data) })
        try { loop.start(cfg.sendNewestAtStart) } catch (e: Exception) { SendState.problem = "Cannot read the photos: ${e.message}" }
        var wait = 0L
        while (true) {
            val s = if (wait > 0) signals.poll(wait, TimeUnit.MILLISECONDS) else Signal.CHANGE
            if (s == Signal.STOP || run.stopped) return
            val force = s == Signal.FORCE
            while (signals.remove(Signal.CHANGE)) Unit    // one look at the folder covers all the changes so far
            wakeLock?.acquire(120_000)
            val r = try { loop.step(force) } catch (e: Exception) { StepResult.Failed(Photo(-1, "", 0), e) }
            wakeLock?.let { if (it.isHeld) it.release() }
            if (run.stopped) return                       // stopped during the upload: the next run reports
            wait = when (r) {
                is StepResult.Sent -> {
                    SendState.sentCount++
                    SendState.lastSent = "${r.photo.name} at ${clock.format(Date())} (${mb(r.bytes)}, ${"%.1f".format(Locale.ROOT, r.millis / 1000.0)} s)"
                    SendState.problem = ""
                    Log.i(TAG, "Sent ${SendState.lastSent}")
                    updateNotification()
                    0L                                    // look again at once: a newer photo may be waiting
                }
                is StepResult.NotReady -> NOT_READY_MS
                is StepResult.Failed -> {
                    val what = if (r.photo.name.isEmpty()) "Cannot read the photos" else "${r.photo.name} not sent"
                    SendState.problem = "$what: ${Connect.problemText(r.error, cfg.timeoutSeconds)}. Trying again."
                    Log.w(TAG, SendState.problem)
                    updateNotification()
                    RETRY_MS
                }
                StepResult.Idle -> {
                    val other = library.otherType?.takeIf { it.substringAfterLast('.').isNotEmpty() }
                    val hint = if (other == null) "" else "The newest photo $other is not sent: its type " +
                        "${other.substringAfterLast('.').lowercase(Locale.ROOT)} is not in [Photos] extensions. Set the camera to JPEG " +
                        "(on Samsung: Camera settings, Picture formats, HEIF pictures off), or add the type to extensions here and in " +
                        "Live Photo Show Basic (Windows and Android only: the Raspberry Pi shows JPEG only)."
                    if (hint != SendState.problem && (hint.isNotEmpty() || SendState.problem.startsWith("The newest photo "))) {
                        SendState.problem = hint
                        if (hint.isNotEmpty()) Log.w(TAG, hint)
                        updateNotification()
                    }
                    POLL_MS
                }
            }
        }
    }

    private fun upload(cfg: Config, name: String, data: ByteArray) {
        val network = Networks.serverNetwork(this, cfg)
        SendState.network = network?.second ?: "hotspot or default network"
        FtpClient(network?.first?.socketFactory).use { ftp ->
            ftp.connect(cfg.address, cfg.port, cfg.timeoutSeconds * 1000)
            ftp.login(cfg.user, cfg.password)?.let { throw IOException("login refused: $it") }
            if (cfg.folder.isNotEmpty()) ftp.changeOrMakeFolder(cfg.folder)
            ftp.store(name, data)
        }
    }

    private fun mb(bytes: Int) = "%.1f MB".format(Locale.ROOT, bytes / 1_048_576.0)

    private fun goForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)   // channels: from Android 8
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Sending photos", NotificationManager.IMPORTANCE_LOW))
        val n = notification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, n)
    }

    private fun updateNotification() {
        if (!SendState.running) return
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification())
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, SendService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val text = when {
            SendState.problem.isNotEmpty() -> SendState.problem
            SendState.lastSent.isNotEmpty() -> "Last: ${SendState.lastSent}"
            else -> "Waiting for a new photo"
        }
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
            else Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        return builder
            .setSmallIcon(android.R.drawable.ic_menu_upload)
            .setContentTitle("Sending photos to ${SendState.target}")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }
}
