package io.github.gretchycat.infiniselect

import android.os.Bundle
import android.os.Parcel
import android.util.Base64

/** Transports Folder's opaque snapshot; only Folder interprets its navigation contents. */
internal object EmbeddedLocationCodec {
    private const val MAX_BYTES = 1024 * 1024
    fun encode(location: Bundle): String {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(location)
            val bytes = parcel.marshall()
            require(bytes.size <= MAX_BYTES) { "Browser location is too large" }
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally { parcel.recycle() }
    }
    fun decode(value: String): Bundle {
        require(value.length <= MAX_BYTES * 2) { "Browser location is too large" }
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        require(bytes.size <= MAX_BYTES)
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            val location = requireNotNull(parcel.readBundle(EmbeddedLocationCodec::class.java.classLoader))
            require(location.getInt("locationVersion") == 1)
            require(location.getBundle(EmbeddedBrowserProtocol.STATE) != null)
            require(!location.getBoolean(EmbeddedBrowserProtocol.LOCK_ROOT) ||
                location.getString(EmbeddedBrowserProtocol.DIRECTORY) != null)
            location
        } finally { parcel.recycle() }
    }
}
