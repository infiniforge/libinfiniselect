package io.github.gretchycat.infiniselect

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** Android document mechanics are centralized here; callers retain opaque URI identity. */
object DocumentAccess {
    object Document {
        const val MIME_TYPE_DIR = DocumentsContract.Document.MIME_TYPE_DIR
        const val COLUMN_DOCUMENT_ID = DocumentsContract.Document.COLUMN_DOCUMENT_ID
        const val COLUMN_DISPLAY_NAME = DocumentsContract.Document.COLUMN_DISPLAY_NAME
    }
    const val EXTRA_INITIAL_URI = DocumentsContract.EXTRA_INITIAL_URI
    const val INITIAL_URI = DocumentsContract.EXTRA_INITIAL_URI
    const val DIRECTORY_MIME_TYPE = DocumentsContract.Document.MIME_TYPE_DIR
    const val DOCUMENT_ID = DocumentsContract.Document.COLUMN_DOCUMENT_ID
    const val DISPLAY_NAME = DocumentsContract.Document.COLUMN_DISPLAY_NAME

    @JvmStatic fun getDocumentId(uri: Uri): String = documentId(uri)
    @JvmStatic fun getTreeDocumentId(uri: Uri): String = treeDocumentId(uri)
    @JvmStatic fun buildDocumentUriUsingTree(tree: Uri, id: String): Uri = documentUsingTree(tree, id)
    @androidx.annotation.RequiresApi(26)
    @JvmStatic fun findDocumentPath(resolver: android.content.ContentResolver, uri: Uri): DocumentsContract.Path? =
        DocumentsContract.findDocumentPath(resolver, uri)

    @JvmStatic fun isTreeUri(uri: Uri): Boolean = DocumentsContract.isTreeUri(uri)
    @JvmStatic fun documentId(uri: Uri): String = DocumentsContract.getDocumentId(uri)
    @JvmStatic fun treeDocumentId(uri: Uri): String = DocumentsContract.getTreeDocumentId(uri)
    @JvmStatic fun documentUsingTree(tree: Uri, id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    @androidx.annotation.RequiresApi(26)
    @JvmStatic fun documentPath(context: Context, uri: Uri): List<String>? =
        DocumentsContract.findDocumentPath(context.contentResolver, uri)?.path

    @JvmStatic fun directoryDocument(uri: Uri): Uri = if (DocumentsContract.isTreeUri(uri)) {
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrElse { DocumentsContract.getTreeDocumentId(uri) }
        DocumentsContract.buildDocumentUriUsingTree(uri, id)
    } else uri

    /** A directory grant must cover child documents, whose IDs are opaque. */
    @JvmStatic fun directoryTree(uri: Uri): Uri = DocumentsContract.buildTreeDocumentUri(
        requireNotNull(uri.authority), if (DocumentsContract.isTreeUri(uri)) DocumentsContract.getTreeDocumentId(uri)
            else DocumentsContract.getDocumentId(uri))

    @JvmStatic fun createDocument(context: Context, parent: Uri, mime: String, name: String): Uri? =
        DocumentsContract.createDocument(context.contentResolver, directoryDocument(parent), mime, name)

    @JvmStatic fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        }

    @JvmStatic fun documentExists(context: Context, uri: Uri): Boolean =
        context.contentResolver.query(uri, arrayOf(DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true

    @JvmStatic fun thumbnail(context: Context, uri: Uri, size: Int): android.graphics.Bitmap? {
        val flags = context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        } ?: 0L
        return if (flags and DocumentsContract.Document.FLAG_SUPPORTS_THUMBNAIL.toLong() != 0L)
            DocumentsContract.getDocumentThumbnail(context.contentResolver, uri, android.graphics.Point(size, size), null)
        else null
    }
}
