package io.github.gretchycat.infiniselect

import android.content.Context
import android.net.Uri
import android.os.Bundle
import java.io.Closeable
import java.io.File

/** Public relay client. Call on a worker; storage privileges remain with InfiniFolder. */
object FolderStorage {
    const val LIST = "io.github.gretchycat.infiniselect.LIST_DIRECTORY"
    const val COLLECTION = "io.github.gretchycat.infiniselect.SHORTCUT_COLLECTION"

    fun available(context: Context): Boolean =
        context.packageManager.resolveContentProvider(
            FileSelectionContract.INFINIFOLDER_SELECTION_AUTHORITY,
            0,
        ) != null

    internal fun call(context: Context, method: String, extras: Bundle): Bundle =
        context.contentResolver.call(
            Uri.parse("content://" + FileSelectionContract.INFINIFOLDER_SELECTION_AUTHORITY),
            method,
            null,
            extras,
        )
            ?: throw UnsupportedOperationException(
                "Update InfiniFolder to use relayed browsing and collections"
            )

    data class Entry(
        val uri: Uri,
        val name: String,
        val label: String,
        val mime: String,
        val directory: Boolean,
        val size: Long?,
        val modified: Long,
        val symbolicLink: Boolean = false,
        val readError: String? = null,
        val fileUri: Uri? = null,
    )

    data class Listing(val entries: List<Entry>, val loading: Boolean, val notice: String?)

    /**
     * Keeps completed directory listings in memory for one item load. Reuse this instance
     * across detection and import, then close it. A listing does not grant access to any entry.
     */
    class ListingCache(private val context: Context) : Closeable {
        private val listings = LinkedHashMap<String?, Listing>(16, 0.75f, true)
        private var entryCount = 0
        private var closed = false

        fun list(directory: Uri?): Listing {
            val key = directory?.toString()
            synchronized(this) {
                check(!closed) { "Directory listing cache is closed" }
                listings[key]?.let { return it }
            }

            val listing = FolderStorage.list(context, directory)
            if (listing.loading || listing.notice != null) return listing
            synchronized(this) {
                if (closed) return listing
                listings[key]?.let { return it }
                val snapshot = listing.copy(entries = java.util.Collections.unmodifiableList(listing.entries))
                listings[key] = snapshot
                entryCount += snapshot.entries.size
                while (listings.size > 4096 || entryCount > 200_000) {
                    val oldest = listings.entries.iterator()
                    entryCount -= oldest.next().value.entries.size
                    oldest.remove()
                }
                return snapshot
            }
        }

        @Synchronized
        override fun close() {
            closed = true
            listings.clear()
            entryCount = 0
        }
    }

    fun list(context: Context, directory: Uri?): Listing {
        val entries = linkedMapOf<String, Entry>()
        var offset = 0
        var loading = false
        var notice: String? = null
        do {
            val reply =
                call(
                    context,
                    LIST,
                    Bundle().apply {
                        putString("directory", directory?.toString())
                        putInt("offset", offset)
                    },
                )
            require(reply.getInt("version") == 1) { "Unsupported directory relay version" }
            for (row in DirectoryListingEntry.decodePage(reply.getString("entries") ?: "[]")) {
                entries[row.uri] =
                    Entry(
                        Uri.parse(row.uri),
                        row.name,
                        row.label,
                        row.mime,
                        row.directory,
                        row.size,
                        row.modified,
                        row.symbolicLink,
                        row.readError,
                        row.fileUri?.let(Uri::parse),
                    )
            }
            loading = loading || reply.getBoolean("loading")
            notice = reply.getString("notice") ?: notice
            val next = reply.getInt("next", -1)
            require(next < 0 || next > offset) { "Directory relay did not advance" }
            offset = next
            require(entries.size <= 20000) { "Directory is too large to display" }
        } while (offset >= 0)
        return Listing(entries.values.toList(), loading, notice)
    }
}

/**
 * Per-client link collections; uses Folder IPC, with app-private storage only when Folder is
 * absent.
 */
@androidx.annotation.RequiresApi(26)
class ShortcutCollections(private val context: Context, private val clientId: String) {
    init {
        CollectionScope.namespace(clientId, context.packageName)
    }

    val relayed: Boolean
        get() = FolderStorage.available(context)

    private fun request(
        operation: String,
        kind: String,
        system: String?,
        shortcut: FileShortcut? = null,
        touch: Boolean = false,
    ): Bundle {
        return FolderStorage.call(
            context,
            FolderStorage.COLLECTION,
            Bundle().apply {
                putString("client", clientId)
                putString("operation", operation)
                putStringArrayList("segments", ArrayList(listOfNotNull(kind, system)))
                shortcut?.let { putString("shortcut", it.encode()) }
                putBoolean("touch", touch)
            },
        )
    }

    private fun local(kind: String, system: String?): File =
        CollectionScope.directory(
                context.filesDir,
                context.packageName,
                clientId,
                listOfNotNull(kind, system),
            )
            .apply { check(isDirectory || mkdirs()) { "Cannot create private collection" } }

    fun migrateProfile(kind: String, from: String, to: String) {
        if (relayed) FolderStorage.call(context, FolderStorage.COLLECTION, Bundle().apply {
            putString("client", clientId); putString("operation", "migrate")
            putStringArrayList("segments", arrayListOf(kind,to))
            putStringArrayList("fromSegments", arrayListOf(kind,from))
        }) else CollectionScope.migrate(context.filesDir, context.packageName, clientId, listOf(kind,from), listOf(kind,to))
    }

    fun directory(kind: String, system: String? = null): Uri =
        if (relayed)
            Uri.parse(
                request("directory", kind, system).getString("uri")
                    ?: error("Missing collection URI")
            )
        else Uri.fromFile(local(kind, system))

    fun put(kind: String, system: String, shortcut: FileShortcut, touch: Boolean = false): Uri =
        if (relayed)
            Uri.parse(
                request("put", kind, system, shortcut, touch).getString("uri")
                    ?: error("Missing link URI")
            )
        else
            Uri.fromFile(
                shortcut.writeTo(local(kind, system)).apply {
                    if (touch) setLastModified(System.currentTimeMillis())
                }
            )

    /** Refresh link metadata without recreating a removed favorite. */
    fun updateExisting(kind: String, system: String, shortcut: FileShortcut) {
        if (relayed) request("update", kind, system, shortcut)
        else shortcut.updateExisting(local(kind, system))
    }

    /** Publish caller-owned prepared media into its collection namespace without storage permissions. */
    @JvmOverloads fun publishMedia(segments: List<String>, relative: String, file: File, progress:((Long,Long)->Unit)?=null): Uri {
        require(segments.firstOrNull()=="media")
        require(file.isFile && file.length() in 1..(4L*1024*1024*1024)) {"Invalid prepared media"}
        if(!relayed) {
            val directory=CollectionScope.directory(context.filesDir,context.packageName,clientId,segments)
            check(directory.isDirectory || directory.mkdirs())
            return Uri.fromFile(file.inputStream().use {CollectionScope.publishMedia(directory,relative,it,file.length(),progress ?: {_,_->})})
        }
        val source=InfiniSelect.createFileDocument(context,file,file.name,"application/octet-stream")
        val folder=context.packageManager.resolveContentProvider(FileSelectionContract.INFINIFOLDER_SELECTION_AUTHORITY,0)
            ?: throw IllegalStateException("InfiniFolder is unavailable")
        context.grantUriPermission(folder.packageName,source,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val receiver=progress?.let {callback -> object:android.os.ResultReceiver(null) {
            override fun onReceiveResult(code:Int,data:Bundle?) {if(data!=null)callback(data.getLong("bytes"),data.getLong("total"))}
        }}
        try {
            val result=FolderStorage.call(context,FolderStorage.COLLECTION,Bundle().apply {
                putString("client",clientId);putString("operation","publish-media")
                putStringArrayList("segments",ArrayList(segments));putString("relative",relative)
                putString("source",source.toString());putLong("bytes",file.length())
                receiver?.let {putParcelable("progress",it.forIpc())}
            })
            return Uri.parse(requireNotNull(result.getString("uri")))
        } finally {context.revokeUriPermission(folder.packageName,source,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)}
    }

    /** Delete this caller's newly allocated UUID media session; never collection links or source media. */
    fun discardMedia(segments: List<String>) {
        require(segments.firstOrNull()=="media" && segments.size in 2..4 &&
            segments.last().matches(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))) {"Invalid media session"}
        if(!relayed)CollectionScope.discardMedia(CollectionScope.directory(context.filesDir,context.packageName,clientId,segments))
        else FolderStorage.call(context,FolderStorage.COLLECTION,Bundle().apply {
            putString("client",clientId);putString("operation","discard-media");putStringArrayList("segments",ArrayList(segments))
        })
    }

    fun remove(kind: String, system: String, shortcut: FileShortcut) {
        if (relayed) request("remove", kind, system, shortcut)
        else CollectionScope.remove(local(kind, system), shortcut.targetUri)
    }
}
