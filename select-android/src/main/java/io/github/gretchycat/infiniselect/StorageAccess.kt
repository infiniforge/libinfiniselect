package io.github.gretchycat.infiniselect

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.FileNotFoundException

/** Android-native storage operations. Each returned stream/descriptor belongs to its caller. */
object StorageAccess {
    enum class Support { SUPPORTED, UNSUPPORTED, UNKNOWN }
    data class Capabilities(val readable: Support, val writable: Support, val directory: Boolean,
        val seekable: Support = Support.UNKNOWN, val persisted: Boolean = false)

    @JvmStatic fun openRead(context: Context, uri: Uri): java.io.InputStream =
        context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("Provider returned no readable stream")
    @JvmStatic fun openWrite(context: Context, uri: Uri): java.io.OutputStream =
        context.contentResolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException("Provider returned no writable stream")
    /** Random access is provider-dependent; pipes remain pipes and are never copied to a temporary file. */
    fun openDescriptor(context: Context, uri: Uri, writable: Boolean = false): ParcelFileDescriptor =
        context.contentResolver.openFileDescriptor(uri, if (writable) "rw" else "r")
            ?: throw FileNotFoundException("Provider returned no descriptor")

    /** Lazy positional byte window. Backing access is library-owned, bounded and released with the descriptor. */
    @Throws(java.io.IOException::class) @JvmStatic fun openReadWindow(context: Context, uri: Uri, offset: Long, length: Long): ParcelFileDescriptor =
        ReadWindowDescriptor.open(context,uri.toString(),offset,length) {openRandomAccess(context,uri)}

    @Throws(java.io.IOException::class) @JvmStatic fun openReadWindow(context: Context, source: ResolvedSource, offset: Long, length: Long): ParcelFileDescriptor {
        require(source.sizeBytes==null || (offset>=0 && length>0 && offset<=source.sizeBytes!!-length)) {"Window exceeds source size"}
        return ReadWindowDescriptor.open(context,source.authoritativeUri.toString(),offset,length) {
            val current=InfiniSelect.requireSource(context,source.authoritativeUri.toString())
            require(source.sizeBytes==null || current.sizeBytes==null || source.sizeBytes==current.sizeBytes) {"Selected source changed size"}
            openRandomAccess(context,current.contentUri)
        }
    }

    /** Opens only the granted selected document; no URI rewriting, download or staging fallback.
     * For writes, select with OpenRequest(writable=true). Read-only Folder relays stay read-only. */
    @Throws(java.io.IOException::class) @JvmStatic @JvmOverloads fun openRandomAccess(context: Context, item: SelectionItem, writable: Boolean = false): RandomAccessSource =
        openRandomAccess(context,item.contentUri,writable)

    @Throws(java.io.IOException::class) @JvmStatic @JvmOverloads fun openRandomAccess(context: Context, uri: Uri, writable: Boolean = false): RandomAccessSource =
        openRandomAccessOrNull(context, uri, writable)
            ?: throw java.io.IOException("The selected provider does not support random access")

    /** Returns null for a nonseekable descriptor. Permission, open and other I/O errors propagate. */
    @Throws(java.io.IOException::class) @JvmStatic @JvmOverloads
    fun openRandomAccessOrNull(context: Context, uri: Uri, writable: Boolean = false): RandomAccessSource? {
        val descriptor = openDescriptor(context, uri, writable)
        try {
            if (seekable(descriptor) == Support.SUPPORTED) return RandomAccessSource(descriptor, writable)
        } catch (error: Throwable) {
            runCatching { descriptor.close() }.onFailure(error::addSuppressed)
            throw error
        }
        descriptor.close()
        return null
    }

    /** A non-destructive seek probe on the descriptor the caller already owns. */
    fun seekable(descriptor: ParcelFileDescriptor): Support = try {
        android.system.Os.lseek(descriptor.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR)
        Support.SUPPORTED
    } catch (error: android.system.ErrnoException) {
        if (error.errno == android.system.OsConstants.ESPIPE) Support.UNSUPPORTED else throw error
    }

    /** Metadata flags describe the provider's promises. UNKNOWN never authorizes a mutation. */
    fun capabilities(context: Context, uri: Uri): Capabilities {
        val document = DocumentsContract.isDocumentUri(context, uri)
        val flags = if (document) context.contentResolver.query(uri,
            arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) null else cursor.getInt(0)
        } else null
        val directory = context.contentResolver.getType(uri) == DocumentsContract.Document.MIME_TYPE_DIR
        val persisted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri || (DocumentsContract.isTreeUri(it.uri) && it.uri.authority == uri.authority &&
                runCatching { DocumentsContract.getTreeDocumentId(it.uri) == DocumentsContract.getTreeDocumentId(uri) }.getOrDefault(false))
        }
        val readGranted = context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return Capabilities(if (readGranted) Support.SUPPORTED else Support.UNKNOWN,
            if (flags == null) Support.UNKNOWN else if (flags and (if (directory)
                DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE else DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0)
                Support.SUPPORTED else Support.UNSUPPORTED, directory, persisted = persisted)
    }

    /** A stable provider-backed directory and whether this UID can retain its access. */
    data class DirectorySelection(val contentUri: Uri, val retained: Boolean)

    /** Validate actual access, provider capabilities and retention inside the storage gateway.
     * Same-UID providers need no URI grant. Intent flags alone never authorize writes.
     * A retained URI is a provider document reference, not a temporary selection relay.
     */
    @JvmStatic @JvmOverloads
    fun readDirectoryResult(context: Context, result: Intent, writable: Boolean = false): DirectorySelection {
        val uri = result.data ?: throw IllegalArgumentException("No directory was selected")
        require(uri.scheme == "content" && !InfiniSelect.isTemporaryAccessUri(uri)) {
            "Choose a provider-backed directory"
        }
        val document = DocumentAccess.directoryDocument(uri)
        val owner = context.packageManager.resolveContentProvider(uri.authority.orEmpty(), 0)
            ?.applicationInfo?.uid == android.os.Process.myUid()
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        check(owner || context.checkUriPermission(document, android.os.Process.myPid(), android.os.Process.myUid(), access) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            "The selected directory did not grant ${if (writable) "read/write" else "read"} access"
        }
        val metadata = capabilities(context, document)
        require(metadata.directory) { "Choose a directory" }
        check(!writable || metadata.writable == Support.SUPPORTED) { "The selected directory does not allow creating files" }
        persist(context, result)
        // A tree grant is held on its root even when data identifies a nested document.
        if (DocumentsContract.isTreeUri(uri)) {
            persist(context, DocumentAccess.directoryTree(uri), result.flags)
        }
        val retained = owner || context.contentResolver.persistedUriPermissions.any { permission ->
            permission.isReadPermission && (!writable || permission.isWritePermission) &&
                (permission.uri == uri || permission.uri == document ||
                    (DocumentsContract.isTreeUri(uri) && DocumentsContract.isTreeUri(permission.uri) &&
                        permission.uri.authority == uri.authority &&
                        DocumentsContract.getTreeDocumentId(permission.uri) == DocumentsContract.getTreeDocumentId(uri)))
        }
        return DirectorySelection(document, retained)
    }

    const val DIRECTORY_MIME_TYPE = "vnd.android.document/directory"
    const val EXTRA_DIRECTORY_ONLY = "io.github.gretchycat.infiniselect.DIRECTORY_ONLY"
    const val EXTRA_PROMPT_FILE_NAME = "io.github.gretchycat.infiniselect.PROMPT_FILE_NAME"
    const val EXTRA_REQUIRE_FOLDER = "io.github.gretchycat.infiniselect.REQUIRE_FOLDER"
    const val EXTRA_WRITABLE = "io.github.gretchycat.infiniselect.WRITABLE"

    /** A library-owned file chooser; Folder is preferred and SAF is only its absent-companion fallback. */
    @JvmStatic @JvmOverloads
    fun openIntent(context: Context, clientId: String, displayName: String,
        mimeType: String = "*/*", allowMultiple: Boolean = false, writable: Boolean = false): Intent =
        Intent(context, FileSelectActivity::class.java).putExtras(OpenRequest(
            clientId, displayName, listOf(mimeType), allowMultiple,
            initialDirectory = InfiniSelect.defaultDirectory(context, clientId), writable = writable,
        ).toBundle())

    /** Compatibility destination contract for clients that emit their bytes after selection. */
    @JvmStatic
    fun createDocumentIntent(context: Context, clientId: String, displayName: String,
        name: String, mimeType: String): Intent {
        val emptyDocument = InfiniSelect.createDocument(context, name, mimeType, byteArrayOf())
        return SaveRequest(clientId, displayName, name, mimeType, emptyDocument, 0L,
            InfiniSelect.defaultDirectory(context, clientId)).toIntent(context).putExtra(EXTRA_PROMPT_FILE_NAME, true)
    }

    @JvmStatic @JvmOverloads
    fun directoryIntent(context: Context, initialDirectory: Uri? = null, writable: Boolean = false): Intent =
        Intent(context, FileSelectActivity::class.java).putExtras(OpenRequest(
            context.packageName, "Choose folder", listOf(DIRECTORY_MIME_TYPE),
            initialDirectory = initialDirectory, writable = writable,
        ).toBundle()).putExtra(EXTRA_DIRECTORY_ONLY, true)

    fun selectDirectory(activity: Activity, requestCode: Int, initialDirectory: Uri? = null, writable: Boolean = false) {
        activity.startActivityForResult(directoryIntent(activity, initialDirectory, writable), requestCode)
    }

    /** Folder's storage-owner bootstrap: obtain an Android provider grant, never select via itself. */
    @JvmStatic @JvmOverloads
    fun providerDirectoryIntent(context: Context, initialDirectory: Uri? = null, writable: Boolean = true): Intent {
        check(context.packageName == "com.infinifolder") { "Provider authorization belongs to InfiniFolder" }
        return safDirectoryIntent(initialDirectory, writable)
    }

    internal fun safDirectoryIntent(initialDirectory: Uri?, writable: Boolean): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            if (writable) addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            initialDirectory?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }

    @JvmStatic fun persistedPermissions(context: Context): List<android.content.UriPermission> =
        context.contentResolver.persistedUriPermissions

    @JvmStatic fun release(context: Context, uri: Uri, flags: Int) =
        context.contentResolver.releasePersistableUriPermission(uri, flags)

    @JvmStatic fun persist(context: Context, uri: Uri, grantedFlags: Int): Boolean =
        persist(context, Intent().setData(uri).addFlags(grantedFlags))

    /** Browse a directory in Folder; the system document browser is an absent-companion fallback. */
    @JvmStatic fun browseDirectory(context: Context, directory: Uri) {
        val folderInstalled = runCatching { context.packageManager.getApplicationInfo("com.infinifolder", 0); true }.getOrDefault(false)
        val owner = context.packageManager.resolveContentProvider(directory.authority.orEmpty(), 0)
        val tree = if (owner?.applicationInfo?.uid == context.applicationInfo.uid && DocumentsContract.isDocumentUri(context, directory))
            DocumentAccess.directoryTree(directory) else null
        val access = tree?.let(DocumentAccess::directoryDocument) ?: directory
        fun browser(packageName: String) = Intent(Intent.ACTION_VIEW).setPackage(packageName)
            .setDataAndType(access, DIRECTORY_MIME_TYPE)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, access)
            .apply { clipData = android.content.ClipData.newRawUri("Folder", tree ?: access) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        if (folderInstalled) {
            context.startActivity(browser("com.infinifolder"))
            return
        }
        for (systemFiles in listOf("com.google.android.documentsui", "com.android.documentsui")) {
            val fallback = browser(systemFiles)
            if (fallback.resolveActivity(context.packageManager) != null) {
                context.startActivity(fallback)
                return
            }
        }
        context.startActivity(directoryIntent(context, directory).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Forward only access the caller holds; an owning provider already has access. */
    @JvmStatic fun grantTo(context: Context, uri: Uri, recipient: String): Boolean {
        if (uri.scheme != "content") return true
        val recipientUid = runCatching { context.packageManager.getApplicationInfo(recipient, 0).uid }.getOrNull() ?: return false
        val ownerUid = context.packageManager.resolveContentProvider(uri.authority.orEmpty(), 0)?.applicationInfo?.uid
        if (ownerUid == recipientUid) return true
        fun granted(flag: Int) = context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), flag) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted(Intent.FLAG_GRANT_READ_URI_PERMISSION)) return false
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (granted(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        return runCatching { context.grantUriPermission(recipient, uri, flags); true }.getOrDefault(false)
    }

    /** Retain an already granted document; callers may handle SecurityException. */
    @JvmStatic fun retain(context: Context, uri: Uri, grantedAccess: Int) {
        if (InfiniSelect.isTemporaryAccessUri(uri)) throw SecurityException("Temporary access cannot be persisted")
        val flags = grantedAccess and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (flags == 0) throw SecurityException("No document access was granted")
        when (flags) {
            Intent.FLAG_GRANT_READ_URI_PERMISSION -> context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION -> context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            else -> context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    }

    /** Persist only flags actually granted by the result. Returns false for temporary relay references. */
    @JvmStatic fun persist(context: Context, result: Intent): Boolean {
        val uri = result.data ?: return false
        if (result.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION == 0) return false
        val flags = result.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        return try { retain(context, uri, flags); true }
        catch (_: SecurityException) { false }
    }
}
