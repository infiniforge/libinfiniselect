package io.github.gretchycat.infiniselect

import android.database.Cursor
import android.database.MatrixCursor
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.content.Intent
import java.io.File

/** Test-APK-only provider: directories allow CREATE, never the file-only WRITE flag. */
class DirectoryResultTestProvider : DocumentsProvider() {
    override fun onCreate() = true
    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf(
        DocumentsContract.Root.COLUMN_ROOT_ID, DocumentsContract.Root.COLUMN_DOCUMENT_ID)).apply {
        addRow(arrayOf("test", "root"))
    }
    override fun queryDocument(id: String, projection: Array<out String>?): Cursor = MatrixCursor(arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_FLAGS)).apply {
        val directory = id == "root" || id == "readonly"
        addRow(arrayOf(id, id, if (directory) DocumentsContract.Document.MIME_TYPE_DIR else "text/plain",
            if (id == "root") DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE else 0))
    }
    override fun queryChildDocuments(id: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID))
    override fun createDocument(parent: String, mime: String, name: String): String {
        check(parent == "root")
        return "report"
    }
    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        require(id == "report")
        return ParcelFileDescriptor.open(File(requireNotNull(context).cacheDir, "directory-result-report"),
            ParcelFileDescriptor.parseMode(mode))
    }
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "test-grant" && method != "test-revoke") return super.call(method, arg, extras)
        val provider = requireNotNull(context)
        val uri = DocumentsContract.buildTreeDocumentUri(provider.packageName + ".directory-test", "root")
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val identity = android.os.Binder.clearCallingIdentity()
        try {
            if (method == "test-grant") provider.grantUriPermission(requireNotNull(arg), uri, flags or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            else provider.revokeUriPermission(uri, flags)
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
        return Bundle()
    }
}
