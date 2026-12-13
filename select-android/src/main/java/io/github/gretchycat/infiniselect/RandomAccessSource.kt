package io.github.gretchycat.infiniselect

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException

/** Owned seekable descriptor. Positional I/O never changes the shared file cursor.
 * Write permission comes from the selected document and is never inferred from metadata.
 * Operations/close are serialized; writes are in place, not transactions or replacements. */
class RandomAccessSource internal constructor(private val descriptor:ParcelFileDescriptor,val writable:Boolean):Closeable {
 private var closed=false
 private fun checkOpen(){if(closed)throw IOException("Random-access source is closed")}
 private fun bounds(position:Long,data:ByteArray,offset:Int,length:Int) {
  require(position>=0 && length>=0 && offset>=0 && offset<=data.size-length && position<=Long.MAX_VALUE-length) {"Invalid positional I/O range"}
 }
 val size:Long? @Synchronized get() {checkOpen();return descriptor.statSize.takeIf {it>=0}}
 /** Returns bytes read, zero for an empty request, or -1 at EOF. Short reads are permitted. */
 @Throws(IOException::class) @Synchronized @JvmOverloads fun readAt(position:Long,data:ByteArray,offset:Int=0,length:Int=data.size-offset):Int {
  checkOpen();bounds(position,data,offset,length);if(length==0)return 0
  if(Thread.currentThread().isInterrupted)throw InterruptedIOException("Positional read cancelled")
  try {return Os.pread(descriptor.fileDescriptor,data,offset,length,position).let {if(it==0)-1 else it}}
  catch(error:ErrnoException){throw IOException("Positional read failed",error)}
 }
 /** Writes the whole range or throws; a failure may follow a partial in-place write. */
 @Throws(IOException::class) @Synchronized @JvmOverloads fun writeAt(position:Long,data:ByteArray,offset:Int=0,length:Int=data.size-offset) {
  checkOpen();check(writable) {"The selected source was opened read-only"};bounds(position,data,offset,length)
  var written=0
  try {while(written<length) {
   if(Thread.currentThread().isInterrupted)throw InterruptedIOException("Positional write cancelled")
   val n=Os.pwrite(descriptor.fileDescriptor,data,offset+written,length-written,position+written)
   if(n<=0)throw IOException("Positional write made no progress")
   written+=n
  }}catch(error:ErrnoException){throw IOException("Positional write failed after $written bytes",error)}
 }
 @Throws(IOException::class) @Synchronized fun sync() {
  checkOpen();check(writable) {"The selected source was opened read-only"}
  try {Os.fsync(descriptor.fileDescriptor)}catch(error:ErrnoException){throw IOException("The provider could not sync the selected source",error)}
 }
 @Throws(IOException::class) @Synchronized override fun close(){if(!closed){closed=true;descriptor.close()}}
}
