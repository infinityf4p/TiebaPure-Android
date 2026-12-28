package dev.infinityf4p.tiebapure.core.media

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMediaPolicyTest {
    @Test
    fun supportedImageExportsKeepTheDetectedFileFormat() {
        val expected = mapOf(
            "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp",
            "image/avif" to "avif", "image/heic" to "heic", "image/heif" to "heif", "image/bmp" to "bmp",
        )
        assertEquals(expected.keys, MediaFileSignatures.imageMimeTypes)
        expected.forEach { (mime, extension) -> assertEquals(extension, MediaFileSignatures.imageExtension(mime)) }
        val root = Files.createTempDirectory("offline-image-types").toFile()
        try {
            val sample = root.resolve("image")
            for ((brand, mime) in listOf("avif" to "image/avif", "heic" to "image/heic", "mif1" to "image/heif")) {
                sample.writeText("....ftyp" + brand)
                assertEquals(mime, MediaFileSignatures.imageMimeType(sample))
                assertFalse(OfflineMediaPolicy.isSupported(sample, OfflineMediaKind.Video))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun validatesImageAndVideoSignatures() {
        val root = Files.createTempDirectory("offline-media-signatures").toFile()
        try {
            val png = root.resolve("image.bin").apply {
                writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
            }
            val video = root.resolve("video.bin").apply {
                writeBytes(byteArrayOf(0, 0, 0, 16, 0x66, 0x74, 0x79, 0x70, 0x69, 0x73, 0x6f, 0x6d))
            }
            val invalid = root.resolve("invalid.bin").apply { writeText("not media") }

            assertTrue(OfflineMediaPolicy.isSupported(png, OfflineMediaKind.Image))
            assertTrue(OfflineMediaPolicy.isSupported(video, OfflineMediaKind.Video))
            assertFalse(OfflineMediaPolicy.isSupported(invalid, OfflineMediaKind.Image))
            assertFalse(OfflineMediaPolicy.isSupported(invalid, OfflineMediaKind.Video))
        } finally {
            root.deleteRecursively()
        }
    }
}
