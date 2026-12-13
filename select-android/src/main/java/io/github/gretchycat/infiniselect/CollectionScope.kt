package io.github.gretchycat.infiniselect

import java.io.File

/** Shared namespace rules, also enforced by the relay using the verified Android caller package. */
object CollectionScope {
    /** Move a collection profile without overwriting any existing links. */
    fun migrate(base: File, caller: String, client: String, from: List<String>, to: List<String>) {
        require(from.size == to.size && from.dropLast(1) == to.dropLast(1) && from != to)
        val source = directory(base, caller, client, from)
        if (!source.exists()) return
        val target = directory(base, caller, client, to)
        check(target.isDirectory || target.mkdirs())
        for (file in source.listFiles().orEmpty()) {
            require(file.isFile && !java.nio.file.Files.isSymbolicLink(file.toPath())) { "Unexpected collection entry" }
            var destination = File(target, file.name)
            var suffix = 1
            while (destination.exists()) destination = File(target, file.nameWithoutExtension + " (${suffix++})." + file.extension)
            java.nio.file.Files.move(file.toPath(), destination.toPath())
        }
        check(source.delete()) { "Cannot remove migrated collection directory" }
    }

    fun namespace(client: String, callerPackage: String): String {
        require(client.matches(Regex("[a-z][a-z0-9_-]{0,79}"))) { "Invalid collection client" }
        require(callerPackage.matches(Regex("[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+"))) {
            "Invalid caller package"
        }
        return if (
            client.startsWith("infini") && client.length > 6 && callerPackage == "com.$client"
        )
            client.removePrefix("infini")
        else "$callerPackage/$client"
    }

    fun directory(base: File, callerPackage: String, client: String, segments: List<String>): File {
        require(segments.size in 1..4 && segments.all { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) }) {
            "Invalid collection directory"
        }
        val root = File(base.canonicalFile, "infini/" + namespace(client, callerPackage))
        val directory = File(root, segments.joinToString("/"))
        require(
            root.canonicalPath == root.absolutePath &&
                directory.canonicalPath == directory.absolutePath
        ) {
            "Collection paths cannot traverse symbolic links"
        }
        return directory
    }

    fun mediaFile(directory: File, relative: String): File {
        require(relative.isNotBlank() && relative.length<=1024 && !relative.startsWith("/") &&
            !relative.contains('\\') && !relative.contains(':') && relative.none {it=='\u0000' || it=='\n' || it=='\r'} &&
            relative.split('/').all {it.isNotEmpty() && it!="." && it!=".."}) {"Invalid media path"}
        val file=File(directory,relative)
        require(file.canonicalPath==file.absolutePath && file.toPath().startsWith(directory.toPath())) {"Media path traverses a symbolic link"}
        return file
    }

    /** Bounded atomic publication; never replaces an existing file or follows a link. */
    @JvmOverloads fun publishMedia(directory: File, relative: String, input: java.io.InputStream, expected: Long, progress:(Long,Long)->Unit={_,_->}): File = synchronized(directory.canonicalPath.intern()) {
        require(expected in 1..(4L*1024*1024*1024)) {"Invalid media size"}
        val target=mediaFile(directory,relative)
        require(!target.exists()) {"Destination already exists"}
        check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs()) {"Cannot create media directory"}
        mediaFile(directory,relative)
        val temporary=File.createTempFile(".publish-",".part",target.parentFile)
        var lastProgress=0L
        try {
            progress(0,expected)
            temporary.outputStream().use {output ->
                val buffer=ByteArray(128*1024);var bytes=0L
                while(true) {
                    if(Thread.currentThread().isInterrupted)throw java.io.InterruptedIOException("Media publication cancelled")
                    val n=input.read(buffer);if(n<0)break
                    if(n==0)throw java.io.IOException("Media copy made no progress")
                    bytes+=n;require(bytes<=expected) {"Prepared media grew while copying"}
                    output.write(buffer,0,n)
                    val now=System.nanoTime()
                    if(now-lastProgress>=150_000_000L){lastProgress=now;progress(bytes,expected)}
                }
                require(bytes==expected) {"Prepared media changed while copying"}
                output.fd.sync()
            }
            java.nio.file.Files.move(temporary.toPath(),target.toPath())
            progress(expected,expected)
            target
        } finally {temporary.delete()}
    }

    /** Remove only a caller-created UUID media session, waiting for active publication. */
    fun discardMedia(directory: File) = synchronized(directory.canonicalPath.intern()) {
        require(directory.name.matches(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))) {"Media cleanup requires a session UUID"}
        require(directory.canonicalPath==directory.absolutePath) {"Media session traverses a symbolic link"}
        if(directory.exists())java.nio.file.Files.walk(directory.toPath()).use {paths ->
            paths.sorted(java.util.Comparator.reverseOrder()).forEach {java.nio.file.Files.delete(it)}
        }
    }

    fun remove(directory: File, target: String) {
        directory.listFiles().orEmpty().forEach { file ->
            if (
                file.isFile &&
                    file.extension.equals("iflink", true) &&
                    file.length() <= FileShortcut.MAX_BYTES &&
                    runCatching {
                            FileShortcut.decode(
                                    file.inputStream().use {
                                        String(it.readShortcutBytes(), Charsets.UTF_8)
                                    }
                                )
                                .targetUri == target
                        }
                        .getOrDefault(false)
            )
                check(file.delete()) { "Could not remove shortcut" }
        }
    }
}
