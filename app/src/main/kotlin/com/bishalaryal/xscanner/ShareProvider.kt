package com.bishalaryal.xscanner

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Serves exported files / downloaded update APK to share sheet and installer. */
class ShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    private fun fileFor(uri: Uri, forWrite: Boolean = false): File {
        // Only plain file names this app created, only from its own
        // shared/exports/cache dirs. Reject separators and ".." so a
        // crafted URI can never walk out of those directories, even if a
        // grant was handed to another app.
        val name = uri.lastPathSegment ?: throw FileNotFoundException("no name")
        if (name.isBlank() || name.contains('/') || name.contains('\\') ||
            name == "." || name == ".." ||
            !name.lowercase().let { it.endsWith(".pdf") || it.endsWith(".jpg") ||
                it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".apk") })
            throw FileNotFoundException(name)
        val ctx = context!!
        // Camera capture (v0.4.0): the camera app writes the full-size
        // photo into cache/capture via a write grant. Only that dir is
        // writable, and only plain .jpg names this app created.
        if (forWrite) {
            val dir = File(ctx.cacheDir, "capture").apply { mkdirs() }
            val f = File(dir, name)
            if (!f.canonicalPath.startsWith(dir.canonicalPath + File.separator))
                throw FileNotFoundException(name)
            return f
        }
        val dirs = listOf(File(ctx.cacheDir, "shared"),
            File(ctx.filesDir, "exports"), File(ctx.cacheDir, "capture"),
            ctx.cacheDir)
        for (dir in dirs) {
            val f = File(dir, name)
            val canonDir = dir.canonicalPath
            val canon = f.canonicalPath
            if (canon.startsWith(canonDir + File.separator) && f.isFile) return f
        }
        throw FileNotFoundException(name)
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val write = mode.contains("w") || mode.contains("+")
        return if (write) ParcelFileDescriptor.open(fileFor(uri, true),
            ParcelFileDescriptor.MODE_READ_WRITE or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE)
        else ParcelFileDescriptor.open(fileFor(uri),
            ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri): String = when {
        uri.toString().endsWith(".pdf") -> "application/pdf"
        uri.toString().endsWith(".png") -> "image/png"
        uri.toString().endsWith(".apk") -> "application/vnd.android.package-archive"
        else -> "image/jpeg"
    }
    override fun query(uri: Uri, p: Array<out String>?, s: String?,
                       a: Array<out String>?, o: String?): Cursor {
        val f = fileFor(uri)
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf(f.name, f.length()))
        }
    }
    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
