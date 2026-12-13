package io.github.gretchycat.infiniselect

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CollectionScopeTest {
    @Test fun mediaPublicationIsAtomicBoundedAndConfined() {
        val base=Files.createTempDirectory("media-publication").toFile()
        try {
            val directory=CollectionScope.directory(base,"com.infiniplay","infiniplay",listOf("media","favorites","disc"))
            val bytes=ByteArray(128) {it.toByte()}
            val file=CollectionScope.publishMedia(directory,"tracks/a [1] %.bin",bytes.inputStream(),bytes.size.toLong())
            assertArrayEquals(bytes,file.readBytes())
            assertThrows(IllegalArgumentException::class.java) {CollectionScope.publishMedia(directory,"../escape",bytes.inputStream(),128)}
            assertThrows(IllegalArgumentException::class.java) {CollectionScope.publishMedia(directory,"short.bin",bytes.inputStream(),129)}
            assertThrows(IllegalArgumentException::class.java) {CollectionScope.publishMedia(directory,"long.bin",bytes.inputStream(),127)}
            assertFalse(File(directory,"short.bin").exists());assertFalse(File(directory,"long.bin").exists())
            assertThrows(IllegalArgumentException::class.java) {CollectionScope.publishMedia(directory,"tracks/a [1] %.bin",bytes.inputStream(),128)}
            val outside=File(base,"outside").apply {mkdirs()}
            Files.createSymbolicLink(File(directory,"linked").toPath(),outside.toPath())
            assertThrows(IllegalArgumentException::class.java) {CollectionScope.publishMedia(directory,"linked/escape.bin",bytes.inputStream(),128)}
            assertFalse(File(outside,"escape.bin").exists())
            assertTrue(directory.walkTopDown().none {it.name.endsWith(".part")})
        }finally {base.deleteRecursively()}
    }

    @Test fun discardingSessionRemovesAllGeneratedKindsWithoutFollowingLinksOrTouchingPreviousMedia() {
        val base=Files.createTempDirectory("favorite-rollback").toFile()
        try {
            val directory=CollectionScope.directory(base,"com.infiniplay","infiniplay",listOf("media","favorites",java.util.UUID.randomUUID().toString()))
            val previous=File(directory.parentFile,java.util.UUID.randomUUID().toString()).apply {mkdirs()}
            val existing=File(previous,"previous.zip").apply {writeText("keep")}
            val source=File(base,"source.bin").apply {writeText("original")}
            for(name in listOf("disc.cue","tracks/track01.bin","tracks/track02.flac","disc.zip"))
                CollectionScope.publishMedia(directory,name,byteArrayOf(1,2,3).inputStream(),3)
            File(directory,".publish-leftover.part").writeText("partial")
            Files.createSymbolicLink(File(directory,"source-link").toPath(),source.toPath())
            CollectionScope.discardMedia(directory)
            assertFalse(directory.exists());assertEquals("keep",existing.readText());assertEquals("original",source.readText())
            CollectionScope.discardMedia(directory)
            assertThrows(IllegalArgumentException::class.java) {CollectionScope.discardMedia(directory.parentFile)}
        }finally {base.deleteRecursively()}
    }

    @Test fun discardWaitsForActivePublisherThenRemovesItsCompletedOutput() {
        val base=Files.createTempDirectory("favorite-publish-race").toFile()
        try {
            val directory=File(base,java.util.UUID.randomUUID().toString())
            val entered=java.util.concurrent.CountDownLatch(1);val release=java.util.concurrent.CountDownLatch(1)
            val failure=java.util.concurrent.atomic.AtomicReference<Throwable>()
            val publisher=Thread {
                try {CollectionScope.publishMedia(directory,"disc.bin",byteArrayOf(1,2,3).inputStream(),3) {done,_ ->
                    if(done==0L){entered.countDown();check(release.await(5,java.util.concurrent.TimeUnit.SECONDS))}
                }}catch(error:Throwable){failure.set(error)}
            }
            publisher.start();assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS))
            val cleanup=Thread {try {CollectionScope.discardMedia(directory)}catch(error:Throwable){failure.set(error)}}
            cleanup.start();release.countDown();publisher.join(5000);cleanup.join(5000)
            assertFalse(publisher.isAlive);assertFalse(cleanup.isAlive);assertNull(failure.get());assertFalse(directory.exists())
        }finally {base.deleteRecursively()}
    }

    @Test
    fun verifiedAppGetsRequestedPlayDirectoryOtherCallersCannotClaimIt() {
        val base = Files.createTempDirectory("collection-scope").toFile()
        try {
            assertEquals(
                File(base.canonicalFile, "infini/play/recents/nes"),
                CollectionScope.directory(
                    base,
                    "com.infiniplay",
                    "infiniplay",
                    listOf("recents", "nes"),
                ),
            )
            val other =
                CollectionScope.directory(
                    base,
                    "org.example.viewer",
                    "infiniplay",
                    listOf("recents", "nes"),
                )
            assertTrue(other.path.contains("infini/org.example.viewer/infiniplay/"))
            assertFalse(other.path.startsWith(File(base, "infini/play/").path))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun rejectsTraversalAndSymbolicLinkEscapes() {
        val base = Files.createTempDirectory("collection-scope").toFile()
        val outside = Files.createTempDirectory("collection-outside").toFile()
        try {
            for (segment in listOf("..", ".", "/games", "recents/nes", "%2e%2e", "")) {
                assertThrows(IllegalArgumentException::class.java) {
                    CollectionScope.directory(base, "com.infiniplay", "infiniplay", listOf(segment))
                }
            }
            val root = File(base, "infini/play")
            root.mkdirs()
            Files.createSymbolicLink(File(root, "recents").toPath(), outside.toPath())
            assertThrows(IllegalArgumentException::class.java) {
                CollectionScope.directory(
                    base,
                    "com.infiniplay",
                    "infiniplay",
                    listOf("recents", "nes"),
                )
            }
        } finally {
            base.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun removalTouchesOnlyMatchingLinksAndKeepsSourceAndOtherLinks() {
        val base = Files.createTempDirectory("collection-scope").toFile()
        try {
            val source = File(base, "original.gen").apply { writeText("original") }
            val dir = File(base, "links")
            val favorite = FileShortcut(source.toURI().toString(), "original.gen").writeTo(dir)
            val other = FileShortcut("file:///other.gen", "other.gen").writeTo(dir)
            CollectionScope.remove(dir, source.toURI().toString())
            assertFalse(favorite.exists())
            assertTrue(other.exists())
            assertEquals("original", source.readText())
        } finally {
            base.deleteRecursively()
        }
    }
}
