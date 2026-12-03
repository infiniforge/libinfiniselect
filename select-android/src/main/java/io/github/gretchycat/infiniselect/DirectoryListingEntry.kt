package io.github.gretchycat.infiniselect

import org.json.JSONArray
import org.json.JSONObject

/** Version-1 directory-listing JSON record. Location is authoritative, never a read grant. */
data class DirectoryListingEntry(
    val uri: String,
    val name: String,
    val label: String,
    val mime: String,
    val directory: Boolean,
    val size: Long?,
    val modified: Long,
    val symbolicLink: Boolean = false,
    val readError: String? = null,
    /** Original file identity when [uri] is its browsable container location. */
    val fileUri: String? = null,
) {
    fun toJson(): JSONObject =
        JSONObject().apply {
            put("uri", uri)
            put("name", name)
            put("label", label)
            put("mime", mime)
            put("directory", directory)
            put("size", size ?: -1L)
            put("modified", modified)
            put("symbolicLink", symbolicLink)
            readError?.let { put("readError", it) }
            fileUri?.let { put("fileUri", it) }
        }

    companion object {
        fun decodePage(json: String): List<DirectoryListingEntry> {
            require(json.toByteArray(Charsets.UTF_8).size <= 384 * 1024) {
                "Directory page exceeds the relay limit"
            }
            val rows = JSONArray(json)
            require(rows.length() <= 256) { "Too many entries in directory page" }
            return (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                val uri = row.getString("uri")
                require(hasAbsoluteResourceScheme(uri)) {
                    "Directory entry needs an authoritative URI"
                }
                val fileUri = if (row.isNull("fileUri")) null else row.optString("fileUri").takeIf(String::isNotBlank)
                require(fileUri == null || hasAbsoluteResourceScheme(fileUri)) { "Container file needs an authoritative URI" }
                val name = row.getString("name")
                DirectoryListingEntry(
                    uri,
                    name,
                    row.optString("label", name),
                    row.getString("mime"),
                    row.getBoolean("directory"),
                    row.optLong("size", -1).takeIf { it >= 0 },
                    row.optLong("modified", 0),
                    row.optBoolean("symbolicLink", false),
                    if (row.isNull("readError")) null else row.optString("readError").takeIf(String::isNotBlank),
                    fileUri,
                )
            }
        }
    }
}
