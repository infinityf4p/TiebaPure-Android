package dev.infinityf4p.tiebapure

import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.designsystem.ReaderTypefaceRegistry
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
class AppReaderFontsDeviceTest {
    private fun withStore(test: suspend (File, () -> AppReaderFontStore) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "font-test-${UUID.randomUUID()}").apply { check(mkdir()) }
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = root
        }
        val stores = mutableListOf<AppReaderFontStore>()
        try {
            test(root) { AppReaderFontStore(isolated).also { stores.add(it) } }
        } finally {
            stores.flatMap { it.entries.value }.forEach { ReaderTypefaceRegistry.unregister(it.id) }
            root.deleteRecursively()
        }
    }

    private fun systemFont() = File("/system/fonts").listFiles().orEmpty()
        .filter { it.isFile && it.extension == "ttf" && it.length() in 1..2_000_000L }
        .minByOrNull { it.length() } ?: error("No system test font")

    @Test fun aRenamedTextFileIsNotAFont() = withStore { root, factory ->
        val font = File(root, "bad.ttf").apply { writeText("not a font") }
        val store = factory()
        store.load()
        val revision = store.revision.value
        val result = runCatching { store.import(Uri.fromFile(font).toString()) }
        assertTrue("The platform fallback must not be accepted as an imported font", result.isFailure)
        assertTrue(store.entries.value.isEmpty())
        assertEquals(revision, store.revision.value)
        assertEquals(listOf("fonts.bin"), File(root, "reader-fonts").list().orEmpty().toList())
    }

    @Test fun importsOnceRecoversACorruptIndexAndRemovesDurably() = withStore { root, factory ->
        val source = systemFont().copyTo(File(root, "正文.TTF"))
        val uri = Uri.fromFile(source).toString()
        val store = factory()
        store.load()
        val entry = store.import(uri)
        val revision = store.revision.value
        assertEquals(entry, store.import(uri))
        assertEquals("正文", entry.displayName)
        assertEquals(revision, store.revision.value)
        val directory = File(root, "reader-fonts")
        val file = File(directory, "${entry.id}.ttf")
        assertTrue(file.readBytes().contentEquals(source.readBytes()))
        val reopened = factory().also { it.load() }
        assertEquals(listOf(entry), reopened.entries.value)
        File(directory, "fonts.bin").writeText("invalid")
        val recovered = factory().also { it.load() }
        assertEquals(entry.id, recovered.entries.value.single().id)
        recovered.remove(entry.id)
        assertFalse(file.exists())
        assertTrue(factory().also { it.load() }.entries.value.isEmpty())
    }

    @Test fun failedCatalogWriteRollsBackOnlyNewFiles() = withStore { root, factory ->
        val source = systemFont().copyTo(File(root, "source.ttf"))
        val store = factory().also { it.load() }
        val directory = File(root, "reader-fonts")
        val catalog = File(directory, "fonts.bin")
        check(catalog.delete() && catalog.mkdir())
        val target = File(directory, "${sha256(source)}.ttf")
        val uri = Uri.fromFile(source).toString()
        assertTrue(runCatching { store.import(uri) }.isFailure)
        assertFalse(target.exists())
        source.copyTo(target)
        assertTrue(runCatching { store.import(uri) }.isFailure)
        assertTrue(target.readBytes().contentEquals(source.readBytes()))
        assertTrue(store.entries.value.isEmpty())
        assertFalse(directory.list().orEmpty().any { it.startsWith(".staging-") })
    }

    @Test fun recoveryDoesNotRegisterAFileWithTheCorrectDigestButNoFont() = withStore { root, factory ->
        val directory = File(root, "reader-fonts").apply { check(mkdir()) }
        val bad = File(root, "renamed.ttf").apply { writeText("not a font") }
        bad.copyTo(File(directory, "${sha256(bad)}.ttf"))
        val valid = systemFont()
        valid.copyTo(File(directory, "${sha256(valid)}.ttf"))
        val recovered = factory().also { it.load() }
        assertEquals(listOf(sha256(valid)), recovered.entries.value.map { it.id })
        assertEquals(recovered.entries.value, factory().also { it.load() }.entries.value)
    }

    @Test fun rejectsOversizeInputWithoutChangingTheCatalogOrLeavingTemporaryFiles() = withStore { root, factory ->
        val store = factory().also { it.load() }
        val source = File(root, "huge.otf")
        RandomAccessFile(source, "rw").use { it.setLength(20L * 1024 * 1024 + 1) }
        val result = runCatching { store.import(Uri.fromFile(source).toString()) }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("20 MB"))
        assertTrue(store.entries.value.isEmpty())
        assertEquals(listOf("fonts.bin"), File(root, "reader-fonts").list().orEmpty().toList())
    }
}
