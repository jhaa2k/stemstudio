package com.github.sevagh.demucs_android

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Read-only provider. Only explicit per-file grants on generated exports. */
class StemShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun resolve(uri: Uri): File {
        val app = context ?: throw FileNotFoundException()
        val parts = uri.pathSegments
        if (uri.authority != "${app.packageName}.stemshare" || parts.size != 2 ||
            !Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}").matches(parts[0]) ||
            !Regex("[\\p{L}\\p{N}_ -]+\\.(?:wav|m4a|aac|flac|zip|mid)").matches(parts[1]))
            throw FileNotFoundException("Invalid export.")
        val root = File(app.cacheDir, "stemstudio-exports").canonicalFile
        val dir = File(root, parts[0]).canonicalFile
        val file = File(dir, parts[1]).canonicalFile
        if (dir.parentFile != root || file.parentFile != dir || !file.isFile)
            throw FileNotFoundException("This export is no longer available.")
        return file
    }

    override fun getType(uri: Uri): String = StemExports.mime(resolve(uri).name)
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Exports are read-only.")
        return ParcelFileDescriptor.open(resolve(uri),ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val file = resolve(uri)
        val columns = projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns.toTypedArray(),1)
        cursor.addRow(columns.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }.toTypedArray<Any?>())
        return cursor
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
