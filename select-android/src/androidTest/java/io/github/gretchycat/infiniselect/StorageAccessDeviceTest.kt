package io.github.gretchycat.infiniselect

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import java.io.File

/** Runs against Android's actual resolver and descriptor APIs; compilation alone is not execution. */
@RunWith(AndroidJUnit4::class)
class StorageAccessDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun testSelectionDocumentCanBeReopenedAndSeekedWithoutStaging() {
        val bytes = byteArrayOf(11, 22, 33, 44)
        val uri = InfiniSelect.createDocument(context, "sample.bin", "application/octet-stream", bytes)
        StorageAccess.openRead(context, uri).use { assertTrue(bytes.contentEquals(it.readBytes())) }
        StorageAccess.openDescriptor(context, uri).use { descriptor ->
            assertEquals(StorageAccess.Support.SUPPORTED, StorageAccess.seekable(descriptor))
            android.system.Os.lseek(descriptor.fileDescriptor, 2, android.system.OsConstants.SEEK_SET)
            val result = ByteArray(1)
            assertEquals(1, android.system.Os.read(descriptor.fileDescriptor, result, 0, 1))
            assertEquals(33, result[0].toInt())
        }
    }
    @Test fun testDirectoryRequestUsesTheLibraryGateway() {
        val intent = StorageAccess.directoryIntent(context, writable = true)
        assertEquals(FileSelectActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra(StorageAccess.EXTRA_DIRECTORY_ONLY, false))
        assertTrue(intent.getBooleanExtra(StorageAccess.EXTRA_WRITABLE, false))
        assertNotEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, intent.action)
    }
    @Test fun testWritableRequestSurvivesGatewayDecodingAndFolderForwarding() {
        val requested = StorageAccess.directoryIntent(context, writable = true)
        val decoded = requireNotNull(requested.readOpenRequest(context))
        assertTrue(decoded.writable)
        val forwarded = Intent(FileSelectionContract.ACTION_SELECT).putExtras(decoded.toBundle())
        assertTrue(forwarded.getBooleanExtra(StorageAccess.EXTRA_WRITABLE, false))
        assertTrue(requireNotNull(forwarded.readOpenRequest(context)).writable)
        val readOnly = StorageAccess.directoryIntent(context, writable = false)
        assertFalse(requireNotNull(readOnly.readOpenRequest(context)).writable)
        val editable = StorageAccess.openIntent(context, "editor", "Editor", "text/csv", writable = true)
        assertTrue(requireNotNull(editable.readOpenRequest(context)).writable)
    }

    @Test fun testDirectoryResultRejectsTemporaryReadRelayEvenWithClaimedWriteFlags() {
        val uri = InfiniSelect.createDocument(context, "not-a-directory", "application/octet-stream", byteArrayOf(1))
        val forged = Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        assertThrows(IllegalArgumentException::class.java) {
            StorageAccess.readDirectoryResult(context, forged, writable = true)
        }
    }

    @Test fun testDirectoryResultUsesHeldCreateGrantAndWritesThroughTheGateway() {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val provider = android.net.Uri.parse("content://${testContext.packageName}.directory-test")
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri(provider.authority, "root")
        context.contentResolver.call(provider, "test-grant", context.packageName, null)
        try {
            // Access already belongs to this UID, even if a forwarding intent has no flags.
            val result = StorageAccess.readDirectoryResult(context, Intent().setData(tree), writable = true)
            assertFalse(result.retained)
            assertEquals(StorageAccess.Support.SUPPORTED, StorageAccess.capabilities(context, result.contentUri).writable)
            val child = requireNotNull(DocumentAccess.createDocument(context, result.contentUri, "text/plain", "report.txt"))
            StorageAccess.openWrite(context, child).use { it.write("report".toByteArray()) }
            StorageAccess.openRead(context, child).use { assertEquals("report", String(it.readBytes())) }
            val retained = StorageAccess.readDirectoryResult(context, Intent().setData(tree).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), writable = true)
            assertTrue(retained.retained)
            StorageAccess.release(context, tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } finally {
            context.contentResolver.call(provider, "test-revoke", context.packageName, null)
        }
        // Claimed flags must never substitute for actual permission after revocation.
        assertThrows(IllegalStateException::class.java) {
            StorageAccess.readDirectoryResult(context, Intent().setData(tree).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION), writable = true)
        }
    }

    @Test fun testDirectoryTreeKeepsItsOpaqueRootAndDocumentIdentity() {
        val document = android.provider.DocumentsContract.buildDocumentUri("test.documents", "opaque/root")
        val tree = DocumentAccess.directoryTree(document)
        assertEquals("opaque/root", android.provider.DocumentsContract.getTreeDocumentId(tree))
        val access = DocumentAccess.directoryDocument(tree)
        assertEquals("opaque/root", android.provider.DocumentsContract.getDocumentId(access))
    }
    @Test fun testDirectoryDocumentDoesNotResetANestedSelectionToItsTreeRoot() {
        val tree = android.provider.DocumentsContract.buildTreeDocumentUri("test.documents", "root")
        val child = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "root/child")
        assertEquals(child, DocumentAccess.directoryDocument(child))
    }
    @Test fun testTemporarySelectionIsNotPersisted() {
        val uri = InfiniSelect.createDocument(context, "temporary", "application/octet-stream", byteArrayOf(1))
        assertFalse(StorageAccess.persist(context, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)))
    }

    @Test fun testLocalFileResolutionReturnsContentAccessAndPreservesFileIdentity() {
        val file = File(context.cacheDir, "authoritative-source.bin").apply {
            writeBytes(byteArrayOf(5, 13, 21, 34))
        }
        val authoritative = android.net.Uri.fromFile(file)
        val resolved = requireNotNull(InfiniSelect.resolveSource(context, authoritative.toString()))

        assertEquals("content", resolved.contentUri.scheme)
        assertEquals(authoritative, resolved.authoritativeUri)
        StorageAccess.openRead(context, resolved.contentUri).use {
            assertArrayEquals(byteArrayOf(5, 13, 21, 34), it.readBytes())
        }
        StorageAccess.openDescriptor(context, resolved.contentUri).use {
            assertEquals(StorageAccess.Support.SUPPORTED, StorageAccess.seekable(it))
        }
    }

    @Test fun testSelectedAccessLinkRemainsReadableWithForeignSafIdentity() {
        val bytes = byteArrayOf(7, 11, 19)
        val content = InfiniSelect.createDocument(context, "selected.csv", "text/csv", bytes)
        val identity = android.net.Uri.parse("content://foreign.documents/tree/home/document/home%2Fselected.csv")
        val resolved = InfiniSelect.requireSelectedSource(context, content, identity.toString())
        assertEquals(content, resolved.contentUri)
        assertEquals(identity, resolved.authoritativeUri)
        StorageAccess.openRead(context, resolved.contentUri).use { assertArrayEquals(bytes, it.readBytes()) }
    }

    @Test fun testUnavailableBackendFailsAtResolutionInsteadOfReturningItsAddressAsAccess() {
        assertThrows(SourceResolutionException::class.java) {
            InfiniSelect.requireSource(context, "infiniselect-test-unsupported://missing/resource.bin")
        }
    }
}
