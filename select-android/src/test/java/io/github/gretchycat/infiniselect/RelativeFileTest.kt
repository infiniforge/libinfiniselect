package io.github.gretchycat.infiniselect

import org.junit.Assert.*
import org.junit.Test

class RelativeFileTest {
    @Test fun bracketedDiscCompanionResolvesThroughPublicGateway() {
        assertEquals("file:///media/Zero_Wing_[NXCD1003].ISO",
            InfiniSelect.resolveRelativeFileText(null, "file:///media/Zero_Wing_[NXCD1003].cue", "Zero_Wing_[NXCD1003].ISO")?.let { java.net.URI(it).path.let { path -> "file://$path" } })
        assertEquals("sftp://server/discs/Track%20%5B1%5D.bin",
            InfiniSelect.resolveRelativeFileText(null, "sftp://server/discs/Disc%20%5BJ%5D.cue", "Track [1].bin"))
    }
    @Test fun literalFilenameKeepsPercentHashQueryAndUnicode() {
        val resolved = requireNotNull(InfiniSelect.resolveRelativeFileText(null, "file:///media/disc.cue", "音楽😀 100% #1?.bin"))
        val uri = java.net.URI(resolved)
        assertEquals("/media/音楽😀 100% #1?.bin", uri.path)
        assertNull(uri.fragment)
        assertNull(uri.query)
    }
    @Test fun existingEscapesAndIpv6AuthorityRemainIntact() {
        assertEquals("sftp://[::1]/media/Track%20%5BJ%5D.bin",
            InfiniSelect.resolveRelativeFileText(null, "sftp://[::1]/media/Disc%20%5BJ%5D.cue", "Track [J].bin"))
        assertEquals("/media/a%20.bin", java.net.URI(requireNotNull(
            InfiniSelect.resolveRelativeFileText(null, "file:///media/disc.cue", "a%20.bin"))).path)
    }
    @Test fun ordinaryUrlQuerySyntaxRemainsUnchanged() {
        assertEquals("https://host/media/track.flac?part[0]=1",
            InfiniSelect.resolveRelativeLocationText(null,"https://host/media/list.m3u","track.flac?part[0]=1"))
    }
    @Test fun filenameCannotEscapeItsDirectory() {
        for (path in listOf("../secret", "/secret", "https://host/secret", "sub/../secret", "bad\nname")) {
            assertThrows(IllegalArgumentException::class.java) {
                InfiniSelect.resolveRelativeFileText(null, "file:///media/disc.cue", path)
            }
        }
    }
}
