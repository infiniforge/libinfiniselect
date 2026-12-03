package io.github.gretchycat.infiniselect

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class DirectoryListingEntryTest {
    @Test
    fun containerKeepsItsFileAddressSeparateFromItsBrowsingAddress() {
        val row = DirectoryListingEntry("archive://opaque", "disc.cue", "disc.cue", "vnd.android.document/directory", true, 200, 0, fileUri="sftp://host/disc.cue")
        assertEquals(row, DirectoryListingEntry.decodePage(JSONArray().put(row.toJson()).toString()).single())
        assertThrows(IllegalArgumentException::class.java) {
            DirectoryListingEntry.decodePage(JSONArray().put(row.copy(fileUri="../disc.cue").toJson()).toString())
        }
    }

    @Test
    fun listingCarriesLinkAndReadFailuresAndAcceptsOlderRecords() {
        val row = DirectoryListingEntry("archive://opaque", "track.bin", "track.bin", "application/octet-stream", false, 1, 0, true, "Unreadable track")
        assertEquals(row, DirectoryListingEntry.decodePage(JSONArray().put(row.toJson()).toString()).single())
        val old = row.toJson().apply { remove("symbolicLink"); remove("readError") }
        assertEquals(row.copy(symbolicLink=false, readError=null), DirectoryListingEntry.decodePage(JSONArray().put(old).toString()).single())
    }

    @Test
    fun jsonKeepsDirectoryAndFileMetadataWithoutImplyingReadGrant() {
        val rows =
            listOf(
                DirectoryListingEntry(
                    "sftp://host/games",
                    "games",
                    "Games",
                    "vnd.android.document/directory",
                    true,
                    null,
                    100,
                ),
                DirectoryListingEntry(
                    "file:///storage/emulated/0/game.gen",
                    "game.gen",
                    "My game",
                    "application/octet-stream",
                    false,
                    524288,
                    200,
                ),
            )
        val json = JSONArray().apply { rows.forEach { put(it.toJson()) } }.toString()
        assertEquals(rows, DirectoryListingEntry.decodePage(json))
        assertFalse(json.contains("contentUri"))
    }

    @Test
    fun rejectsUnboundedPagesAndRelativeLocations() {
        val row =
            DirectoryListingEntry(
                "file:///game",
                "game",
                "game",
                "application/octet-stream",
                false,
                1,
                0,
            )
        val json = JSONArray().apply { repeat(257) { put(row.toJson()) } }.toString()
        assertThrows(IllegalArgumentException::class.java) {
            DirectoryListingEntry.decodePage(json)
        }
        val relative = JSONArray().put(row.copy(uri = "../game").toJson()).toString()
        assertThrows(IllegalArgumentException::class.java) {
            DirectoryListingEntry.decodePage(relative)
        }
    }

    @Test
    fun androidResourcePathsStayOpaqueAcrossDirectoryJson() {
        val uri = "sftp://connection/Console ROMS/100% fun [β] (1991).lnx"
        val row =
            DirectoryListingEntry(
                uri,
                "100% fun [β] (1991).lnx",
                "Game",
                "application/octet-stream",
                false,
                123,
                0,
            )
        assertEquals(
            listOf(row),
            DirectoryListingEntry.decodePage(JSONArray().put(row.toJson()).toString()),
        )
    }
}
