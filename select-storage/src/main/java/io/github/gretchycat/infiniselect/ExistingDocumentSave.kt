package io.github.gretchycat.infiniselect

import android.content.Context
import android.net.Uri
import com.infinifolder.model.ProviderResult
import com.infinifolder.storage.StorageProvider
import com.infinifolder.storage.AndroidStorageProvider
import com.infinifolder.storage.ContentReplacement
import com.infinifolder.storage.ContentRevision
import java.io.File

/**
 * Save edited bytes over an existing location through the shared storage provider.
 * Call on a worker thread; revision checks and rollback recovery are handled centrally.
 */
fun InfiniSelect.save(
    context: Context,
    target: Uri,
    contents: ByteArray,
    expectedRevision: ContentRevision? = null,
    provider: StorageProvider? = null,
    recoveryDirectory: File = File(context.filesDir, "libinfiniselect/save_recovery"),
): ProviderResult<Unit> {
    val storage = provider ?: DocumentSaves.provider(context)
    val ref = storage.refForUri(target)
        ?: return ProviderResult.Failure("No storage provider owns $target")
    return ContentReplacement.replace(
        storage, ref, contents,
        recoveryDirectory,
        expectedRevision,
    )
}


/** Central default for consumer viewers; Folder may supply its advanced provider instead. */
object DocumentSaves {
    fun provider(context: Context): StorageProvider = AndroidStorageProvider(context.applicationContext)
}
