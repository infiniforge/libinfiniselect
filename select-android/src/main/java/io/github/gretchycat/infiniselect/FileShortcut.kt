package io.github.gretchycat.infiniselect

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/**
 * Interoperable version-1 InfiniFolder .iflink document. Stores identities, never access relays.
 */
data class FileShortcut(
    val targetUri: String,
    val displayName: String,
    val mimeType: String = "application/octet-stream",
    val system: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val targetIsDirectory: Boolean = false,
) {
    init {
        require(
            targetUri.isNotBlank() &&
                hasAbsoluteResourceScheme(targetUri) &&
                !isTemporarySelectionReference(targetUri)
        ) {
            "Link needs a durable target"
        }
    }

    fun encode(): String =
        JSONObject()
            .apply {
                put("version", 1)
                put("targetUri", targetUri)
                put("displayNameOverride", displayName)
                put("targetMimeType", mimeType)
                put("targetIsDirectory", targetIsDirectory)
                put("createdAtMillis", createdAtMillis)
                system?.let { put("infiniPlaySystem", it) }
            }
            .toString(2)

    fun updateExisting(directory: java.io.File) {
        val exists = directory.listFiles().orEmpty().any { file ->
            file.isFile && !java.nio.file.Files.isSymbolicLink(file.toPath()) &&
                file.extension.equals("iflink", true) && file.length() <= MAX_BYTES &&
                runCatching { decode(file.readText()).targetUri == targetUri }.getOrDefault(false)
        }
        if (exists) writeTo(directory)
    }

    /** Create one link per authoritative identity, including links created by InfiniFolder. */
    @androidx.annotation.RequiresApi(26)
    fun writeTo(directory: java.io.File): java.io.File {
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create link directory" }
        directory
            .listFiles()
            .orEmpty()
            .firstOrNull { file ->
                file.isFile &&
                    !java.nio.file.Files.isSymbolicLink(file.toPath()) &&
                    file.extension.equals("iflink", true) &&
                    file.length() <= MAX_BYTES &&
                    runCatching {
                            decode(
                                    file.inputStream().use {
                                        String(it.readShortcutBytes(), Charsets.UTF_8)
                                    }
                                )
                                .targetUri == targetUri
                        }
                        .getOrDefault(false)
            }
            ?.let { existing ->
                if (system != null) {
                    val json = JSONObject(existing.readText())
                    if (json.optString("infiniPlaySystem") != system) {
                        json.put("infiniPlaySystem", system)
                        val update = java.io.File.createTempFile(".link-", ".tmp", directory)
                        try {
                            update.writeText(json.toString(2))
                            java.nio.file.Files.move(update.toPath(), existing.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                        } finally { update.delete() }
                    }
                }
                return existing
            }
        val safeStem = displayName
            .replace(Regex("[\\u0000-\\u001F\\u007F/\\\\:*?\"<>|]"), "_")
            .trim()
            .trim('.')
            .take(48)
            .ifBlank { "Link" }
        val temp = java.io.File.createTempFile(".link-", ".tmp", directory)
        try {
            val text = encode()
            require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Link is too large" }
            temp.writeText(text)
            var suffix = 1
            while (true) {
                val numberedStem = if (suffix == 1) safeStem else "$safeStem ($suffix)"
                val target = java.io.File(directory, "$numberedStem.iflink")
                if (directory.listFiles().orEmpty().any { it.name.equals(target.name, ignoreCase = true) }) {
                    suffix++
                    continue
                }
                try {
                    java.nio.file.Files.move(temp.toPath(), target.toPath())
                    return target
                } catch (_: java.nio.file.FileAlreadyExistsException) {
                    suffix++
                }
            }
        } finally {
            temp.delete()
        }
    }

    companion object {
        const val MIME = "application/vnd.infinifolder.shortcut+json"
        const val MAX_BYTES = 128 * 1024

        fun decode(text: String): FileShortcut {
            require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Link is too large" }
            val json = JSONObject(text)
            require(json.optInt("version", 1) == 1) { "Unsupported file link" }
            val target = json.getString("targetUri")
            require(target.isNotBlank() && !isTemporarySelectionReference(target)) {
                "Link needs a durable target"
            }
            return FileShortcut(
                target,
                json.optString("displayNameOverride").ifBlank {
                    target.substringAfterLast('/').ifBlank { "File" }
                },
                json.optString("targetMimeType", "application/octet-stream"),
                json.optString("infiniPlaySystem").takeIf { it.isNotBlank() },
                json.optLong("createdAtMillis", 0),
                json.optBoolean("targetIsDirectory", false),
            )
        }

        fun read(context: Context, uri: Uri): FileShortcut {
            val bytes = StorageAccess.openRandomAccessOrNull(context, uri)?.use { source ->
                require((source.size ?: 0) <= MAX_BYTES) { "Link is too large" }
                val stream = object : java.io.InputStream() {
                    private var position = 0L
                    override fun read(): Int {
                        val byte = ByteArray(1)
                        return if (read(byte) < 0) -1 else byte[0].toInt() and 255
                    }
                    override fun read(bytes: ByteArray, offset: Int, size: Int): Int =
                        source.readAt(position, bytes, offset, size).also { if (it > 0) position += it }
                }
                stream.readShortcutBytes()
            } ?: StorageAccess.openRead(context, uri).use { it.readShortcutBytes() }
            require(bytes.size <= MAX_BYTES) { "Link is too large" }
            return decode(String(bytes, Charsets.UTF_8))
        }
    }
}

internal fun java.io.InputStream.readShortcutBytes(): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (out.size() <= FileShortcut.MAX_BYTES) {
        val n = read(buffer, 0, minOf(buffer.size, FileShortcut.MAX_BYTES + 1 - out.size()))
        if (n < 0) break
        check(n > 0) { "Shortcut read made no progress" }
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
