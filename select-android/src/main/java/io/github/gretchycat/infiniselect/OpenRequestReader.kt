package io.github.gretchycat.infiniselect

import android.content.Intent
import android.net.Uri
import android.os.Build

/** Decode the same request that is forwarded to Folder or its absent-companion fallback. */
internal fun Intent.readOpenRequest(context: android.content.Context): OpenRequest? {
    val clientId = getStringExtra(FileSelectionContract.EXTRA_CLIENT_ID) ?: return null
    return try { OpenRequest(
        clientId = clientId,
        displayName = getStringExtra(FileSelectionContract.EXTRA_DISPLAY_NAME) ?: context.applicationInfo.loadLabel(context.packageManager).toString(),
        mimeTypes = getStringArrayListExtra(FileSelectionContract.EXTRA_MIME_TYPES)?.takeIf { it.isNotEmpty() } ?: arrayListOf("*/*"),
        allowMultiple = getBooleanExtra(FileSelectionContract.EXTRA_ALLOW_MULTIPLE, false),
        writable = getBooleanExtra(StorageAccess.EXTRA_WRITABLE, false),
        initialDirectory = getParcelableExtraCompat(FileSelectionContract.EXTRA_INITIAL_DIRECTORY),
        supportedExtensions = getStringArrayListExtra(FileSelectionContract.EXTRA_SUPPORTED_EXTENSIONS).orEmpty(),
        preferredViewMode = FileViewMode.fromWire(getStringExtra(FileSelectionContract.EXTRA_PREFERRED_VIEW_MODE)),
        fileActions = SelectionAction.fromWire(getStringArrayListExtra(FileSelectionContract.EXTRA_FILE_ACTION_IDS).orEmpty(),
            getStringArrayListExtra(FileSelectionContract.EXTRA_FILE_ACTION_LABELS).orEmpty()),
        newFileType = getStringExtra(FileSelectionContract.EXTRA_NEW_FILE_MIME_TYPE)?.let {
            NewFileType(it, getStringExtra(FileSelectionContract.EXTRA_NEW_FILE_EXTENSION))
        },
        hideUnsupported = getBooleanExtra(FileSelectionContract.EXTRA_HIDE_UNSUPPORTED, false),
        initialScrollY = getIntExtra(FileSelectionContract.EXTRA_INITIAL_SCROLL_Y, 0).coerceAtLeast(0),
        multipleSelectionDelivery = runCatching {
            MultipleSelectionDelivery.valueOf(getStringExtra(FileSelectionContract.EXTRA_MULTIPLE_DELIVERY)
                ?: MultipleSelectionDelivery.ITEM_URIS.name)
        }.getOrDefault(MultipleSelectionDelivery.ITEM_URIS),
        metadataFormat = runCatching {
            SelectionMetadataFormat.valueOf(getStringExtra(FileSelectionContract.EXTRA_METADATA_FORMAT)
                ?: SelectionMetadataFormat.NONE.name)
        }.getOrDefault(SelectionMetadataFormat.NONE),
        allowRecursiveAudioDirectories = getBooleanExtra(
            FileSelectionContract.EXTRA_ALLOW_RECURSIVE_AUDIO_DIRECTORIES, false),
        progressReceiver = getParcelableResultReceiver(FileSelectionContract.EXTRA_PROGRESS_RECEIVER),
    ) } catch (_: Exception) { null }
}

private fun Intent.getParcelableExtraCompat(key: String): Uri? =
    if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, Uri::class.java)
    else @Suppress("DEPRECATION") (getParcelableExtra(key) as? Uri)

private fun Intent.getParcelableResultReceiver(key: String): android.os.ResultReceiver? =
    if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, android.os.ResultReceiver::class.java)
    else @Suppress("DEPRECATION") (getParcelableExtra(key) as? android.os.ResultReceiver)

