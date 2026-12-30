package io.github.hakunm.deepseekharness.local

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

class TestAttachmentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = mimeType

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
        addRow(arrayOf<Any?>(displayName, if (reportSize) payload.size.toLong() else null))
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val target = File(requireNotNull(context).cacheDir, "attachment-provider-payload")
        target.writeBytes(payload)
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = unsupported()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = unsupported()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException()

    companion object {
        @Volatile var payload: ByteArray = ByteArray(0)
        @Volatile var displayName: String = "attachment"
        @Volatile var mimeType: String = "application/octet-stream"
        @Volatile var reportSize: Boolean = true

        fun setPayload(name: String, mime: String, bytes: ByteArray, includeSize: Boolean = true) {
            displayName = name
            mimeType = mime
            payload = bytes
            reportSize = includeSize
        }
    }
}
