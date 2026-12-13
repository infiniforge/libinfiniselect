package io.github.gretchycat.infiniselect

import android.content.Context
import android.content.ContentResolver
import android.os.*
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import java.io.IOException

/** Library-owned lazy ranges. Many emulator paths share at most four open backing handles. */
internal object ReadWindowDescriptor {
    private val reads by lazy { HandlerThread("InfiniSelect range reads").apply { start() } }
    private data class Key(val resolver: ContentResolver, val identity: String)
    private class Source(var open: () -> RandomAccessSource, var references: Int = 0, var handle: RandomAccessSource? = null)
    private val sources=mutableMapOf<Key,Source>()
    private val active=linkedSetOf<Key>()
    private val lock=Any()
    private fun release(key: Key) = synchronized(lock) {
        val source=sources[key] ?: return@synchronized
        if(--source.references==0) {
            sources.remove(key);active.remove(key);runCatching {source.handle?.close()}
        }
    }
    private fun read(key: Key, position: Long, bytes: ByteArray, count: Int): Int = synchronized(lock) {
        val source=sources[key] ?: throw IOException("Selected range is closed")
        try {
            val handle=source.handle ?: run {
                while(active.size>=4) {
                    val oldest=active.first();active.remove(oldest)
                    sources[oldest]?.let {old ->old.handle?.close();old.handle=null}
                }
                source.open().also {source.handle=it}
            }
            active.remove(key);active.add(key)
            handle.readAt(position,bytes,0,count)
        } catch(error:Exception) {
            active.remove(key);runCatching {source.handle?.close()};source.handle=null
            throw if(error is IOException)error else IOException("Cannot read the selected source",error)
        }
    }
    fun open(context: Context, identity: String, offset: Long, length: Long, factory: () -> RandomAccessSource): ParcelFileDescriptor {
        require(offset>=0 && length>0 && offset<=Long.MAX_VALUE-length)
        val key=Key(context.contentResolver,identity)
        synchronized(lock) {sources.getOrPut(key) {Source(factory)}.also {it.open=factory;it.references++}}
        try {
            val callback=object:ProxyFileDescriptorCallback() {
                override fun onGetSize()=length
                override fun onRead(position:Long,size:Int,data:ByteArray):Int {
                    if(position<0 || size<0 || size>data.size)throw ErrnoException("read",OsConstants.EINVAL)
                    if(position>=length || size==0)return 0
                    return try {
                        val wanted=minOf(size.toLong(),length-position).toInt()
                        val count=read(key,offset+position,data,wanted)
                        if(count<=0)throw IOException("Selected source ended before its declared size")
                        count
                    } catch(error:IOException) {throw ErrnoException("read",OsConstants.EIO,error)}
                }
                override fun onWrite(position:Long,size:Int,data:ByteArray):Int=throw ErrnoException("write",OsConstants.EBADF)
                override fun onRelease()=release(key)
            }
            return context.getSystemService(StorageManager::class.java).openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,callback,Handler(reads.looper))
        } catch(error:Throwable) {release(key);throw error}
    }
}
