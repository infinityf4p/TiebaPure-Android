package dev.infinityf4p.tiebapure.core.media

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.model.VoiceContent
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineMediaDeviceTest {
    private fun withRoot(test: suspend (Context, File) -> Unit) = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir, "offline-media-${UUID.randomUUID()}").apply { check(mkdir()) }
        val cache = File(root, "cache").apply { check(mkdir()) }
        val context = object : ContextWrapper(base) {
            override fun getCacheDir() = cache
        }
        val saved = File(root, "saved")
        OfflineMediaPolicy.registerRoot(saved)
        try {
            test(context, saved)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun onlyRegisteredLocalImagesAreCandidatesAndSymlinksAreCheckedAtReadTime() = withRoot { context, root ->
        val outside = File(context.cacheDir, "outside.png").apply { writeText("GIF89a...") }
        val link = File(root, "link.png")
        android.system.Os.symlink(outside.absolutePath, link.absolutePath)
        val uri = Uri.fromFile(link).toString()
        assertFalse(OfflineMediaPolicy.isCandidate(Uri.fromFile(outside).toString()))
        assertFalse(OfflineMediaPolicy.isCandidate("file://elsewhere" + link.absolutePath))
        assertFalse(OfflineMediaPolicy.isCandidate(Uri.fromFile(File(root, "../outside.png")).toString()))
        assertTrue(OfflineMediaPolicy.resolve(uri) == null)
        assertTrue(runCatching { SecureImageDownloadClient(context).download(uri).use {} }.isFailure)
        assertTrue(File(context.cacheDir, "image-exports").list().orEmpty().isEmpty())
        assertTrue(outside.exists())
    }

    @Test fun registeredDirectoryAliasesAreCandidatesButDoNotReplaceCanonicalChecks() = withRoot { context, root ->
        val alias = File(context.cacheDir, "media-link")
        android.system.Os.symlink(root.absolutePath, alias.absolutePath)
        OfflineMediaPolicy.registerRoot(alias)
        val image = File(root, "local.gif").apply { writeText("GIF89a...") }
        val url = Uri.fromFile(File(alias, image.name)).toString()
        assertTrue(OfflineMediaPolicy.isCandidate(url))
        assertTrue(OfflineMediaPolicy.isCandidate(Uri.fromFile(image.canonicalFile).toString()))
        assertEquals(image.canonicalFile, OfflineMediaPolicy.resolve(url))

        // The old link name must not authorize access to a new destination.
        check(alias.delete())
        val other = File(context.cacheDir, "other").apply { check(mkdir()) }
        File(other, image.name).writeText("GIF89a...")
        android.system.Os.symlink(other.absolutePath, alias.absolutePath)
        try {
            assertTrue(OfflineMediaPolicy.resolve(url) == null)
        } finally {
            check(alias.delete())
        }
    }

    @Test fun exportingFromOfflineStorageReleasesOnlyTheCopy() = withRoot { context, root ->
        val image = File(root, "local").apply { writeText("GIF89a...") }
        val uri = Uri.fromFile(image).toString()
        val export = SecureImageDownloadClient(context).download(uri)
        export.use {
            assertEquals("image/gif", it.mimeType)
            assertTrue(image.readBytes().contentEquals(it.file.readBytes()))
        }
        assertFalse(export.file.exists())
        assertTrue(image.exists())
    }

    @Test fun localVoiceAndVideoRespectTheSameCapsAsDownloadedContent() = withRoot { context, root ->
        val video = File(root, "video").apply { writeText("....ftypisom") }
        val voice = File(root, "voice").apply { writeText("audio") }
        val videoUrl = Uri.fromFile(video).toString()
        val content = checkNotNull(VoiceContent.create(
            "a".repeat(32), 500, Uri.fromFile(voice).toString(), offlineOnly = true,
        ))
        val videos = SecureVideoDownloadClient(context)
        val audio = SecureVoiceAudioDownloadClient(context)
        videos.download(videoUrl).use { assertEquals(video.canonicalFile, it.file) }
        audio.download(content).use { assertEquals(voice.canonicalFile, it.file) }
        assertTrue(voice.isFile && video.isFile)
        RandomAccessFile(video, "rw").use { it.setLength(200L * 1024 * 1024 + 1) }
        RandomAccessFile(voice, "rw").use { it.setLength(8L * 1024 * 1024 + 1) }
        assertTrue(runCatching { videos.download(videoUrl).use {} }.isFailure)
        assertTrue(runCatching { audio.download(content).use {} }.isFailure)
    }

    @Test fun anOfflineImageIsNeverMistakenForPlayableVideo() = withRoot { context, root ->
        val image = File(root, "sample").apply { writeText("....ftypavif") }
        val uri = Uri.fromFile(image).toString()
        assertTrue(OfflineMediaPolicy.isSupported(image, OfflineMediaKind.Image))
        assertTrue(runCatching { SecureVideoDownloadClient(context).download(uri).use {} }.isFailure)
    }

    @Test fun videoClientConstructionDoesNotScanOrDeleteFiles() = withRoot { context, _ ->
        val directory = File(context.cacheDir, "video-playback")
        check(directory.mkdir())
        val old = File(directory, "unrelated").apply {
            writeText("unrelated")
            check(setLastModified(1_000))
        }
        SecureVideoDownloadClient(context)
        assertTrue(old.exists())
    }
}
