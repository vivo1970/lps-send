package local.lpssend

import java.util.Locale

/** A photo of the camera folder. [id]: grows with every new photo (MediaStore _ID). */
data class Photo(val id: Long, val name: String, val size: Long)

/** The camera folder: the newest photo with one of the configured extensions, and its bytes. */
interface PhotoLibrary {
    fun newest(): Photo?
    fun read(p: Photo): ByteArray
}

/** Sends one photo to the server (one connection per photo). */
fun interface Uploader {
    fun upload(name: String, data: ByteArray)
}

sealed class StepResult {
    /** No photo newer than the last one sent. */
    object Idle : StepResult()
    /** The newest photo is still being written: try again shortly. */
    data class NotReady(val photo: Photo) : StepResult()
    data class Sent(val photo: Photo, val bytes: Int, val millis: Long) : StepResult()
    data class Failed(val photo: Photo, val error: Exception) : StepResult()
}

/**
 * Only the newest photo is sent: each step looks at the newest photo of the folder and sends it if it is newer
 * than the last one sent. Photos taken during an upload, or while the server cannot be reached, are skipped
 * except the newest. A failed photo is tried again at the next step while it is still the newest.
 * Platform-independent (no Android classes): checked on the computer by LogicChecks.
 */
class SendLoop(private val library: PhotoLibrary, private val uploader: Uploader, private val clock: () -> Long = System::currentTimeMillis) {
    /** _ID of the last photo sent, or of the newest photo at the start (not sent). -1 = none. */
    var lastSentId = -1L
        private set

    /** sendNewest = false: the photos already in the folder are not sent, only the next ones. */
    fun start(sendNewest: Boolean) {
        lastSentId = if (sendNewest) -1L else (library.newest()?.id ?: -1L)
    }

    /** One attempt. force = send the newest photo even if it was already sent ("Send newest photo now"). */
    fun step(force: Boolean = false): StepResult {
        val p = library.newest() ?: return StepResult.Idle
        if (!force && p.id <= lastSentId) return StepResult.Idle
        return try {
            val data = library.read(p)
            if (!complete(p, data)) return StepResult.NotReady(p)
            val t0 = clock()
            uploader.upload(p.name, data)
            if (p.id > lastSentId) lastSentId = p.id
            StepResult.Sent(p, data.size, clock() - t0)
        } catch (e: Exception) {
            StepResult.Failed(p, e)
        }
    }

    companion object {
        /**
         * The camera app publishes a photo when it is written (Android hides pending files), so this is a safety net:
         * the size read matches the size in the library, and a JPEG starts with its marker.
         */
        fun complete(p: Photo, data: ByteArray): Boolean {
            if (data.isEmpty() || (p.size > 0 && data.size.toLong() != p.size)) return false
            val ext = p.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext == "jpg" || ext == "jpeg") return data.size > 4 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte()
            return true
        }

        fun hasExtension(name: String, extensions: List<String>): Boolean {
            val dot = name.lastIndexOf('.')
            return dot > 0 && name.substring(dot + 1).lowercase(Locale.ROOT) in extensions
        }
    }
}

object Subnet {
    /** True when [address] is in the network of [own]/[prefix] (IPv4, 4 bytes each). */
    fun contains(own: ByteArray, prefix: Int, address: ByteArray): Boolean {
        if (own.size != 4 || address.size != 4 || prefix < 0 || prefix > 32) return false
        if (prefix == 0) return false                 // a default route is not "the network of the server"
        var bits = prefix
        for (i in 0..3) {
            val mask = if (bits >= 8) 0xFF else if (bits <= 0) 0 else (0xFF shl (8 - bits)) and 0xFF
            if ((own[i].toInt() and mask) != (address[i].toInt() and mask)) return false
            bits -= 8
        }
        return true
    }
}
