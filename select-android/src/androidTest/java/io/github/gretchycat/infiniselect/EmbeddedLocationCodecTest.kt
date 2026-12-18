package io.github.gretchycat.infiniselect

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EmbeddedLocationCodecTest {
    @Test fun completeOpaqueTrailAndBothScrollAxesRoundTrip() {
        val state = Bundle().apply {
            putString("route", "opaque root → sftp container → archive → current")
            putInt("scroll", 135)
            putInt("scrollX", 287)
        }
        val location = Bundle().apply {
            putInt("locationVersion", 1)
            putBundle(EmbeddedBrowserProtocol.STATE, state)
            putString(EmbeddedBrowserProtocol.LABEL, "Virtual root")
            putBoolean(EmbeddedBrowserProtocol.LOCK_ROOT, false)
        }
        val restored = EmbeddedLocationCodec.decode(EmbeddedLocationCodec.encode(location))
        val result = restored.getBundle(EmbeddedBrowserProtocol.STATE)!!
        assertEquals(state.getString("route"), result.getString("route"))
        assertEquals(135, result.getInt("scroll"))
        assertEquals(287, result.getInt("scrollX"))
        assertNull(restored.getString(EmbeddedBrowserProtocol.DIRECTORY))
    }
    @Test fun invalidOrIncompleteBookmarksAreRejected() {
        for (value in listOf("corrupt", EmbeddedLocationCodec.encode(Bundle()))) {
            assertTrue(runCatching { EmbeddedLocationCodec.decode(value) }.isFailure)
        }
    }
}
