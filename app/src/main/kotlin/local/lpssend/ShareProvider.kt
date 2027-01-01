package local.lpssend

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Export > "Send to another device": the settings file handed to the app the user chooses in the Android share sheet
 * (e-mail, Google Drive, another cloud, Bluetooth...). It serves only the files of the app's cache folder "share", read
 * only, and only to the app the share gave the permission to (not exported, grantUriPermissions). The same file in
 * Live Photo Show Basic.
 */
class ShareProvider : ContentProvider() {
    override fun onCreate() = true

    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException()
        if (!NAME.matches(name)) throw FileNotFoundException()
        val f = File(folder(context ?: throw FileNotFoundException()), name)
        if (!f.isFile) throw FileNotFoundException()
        return f
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "text/plain"

    /** The name and the size, asked by most apps that receive a file. */
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val f = file(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols, 1).apply {
            addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private val NAME = Regex("^[A-Za-z0-9._-]{1,120}\\.ini$")

        fun folder(c: Context) = File(c.cacheDir, "share")

        /** Writes [text] as [name] (the only file kept there) and gives its content:// address. */
        fun put(c: Context, name: String, text: String): Uri {
            require(NAME.matches(name)) { "bad file name" }
            val dir = folder(c)
            dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            File(dir, name).writeText(text)
            return Uri.Builder().scheme("content").authority(c.packageName + ".share").appendPath(name).build()
        }
    }
}
