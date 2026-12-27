package dev.infinityf4p.tiebapure.core.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavedThreadDaoTest {
    @Test
    fun chunkBoundariesAndReplacementKeepTheExactBytes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, TiebaPureDatabase::class.java).build()
        try {
            val dao = database.savedThreadDao()
            val chunk = 256 * 1_024
            for (size in listOf(1, chunk - 1, chunk, chunk + 1, 2 * chunk, 16 * 1_024 * 1_024, 2)) {
                val data = ByteArray(size)
                for (index in data.indices step chunk) data[index] = (index / chunk).toByte()
                data[data.lastIndex] = 37
                val item = SavedThreadEntity(3, "变长快照", "作者", "贴吧", size.toLong(), data)
                dao.upsert(item)
                assertEquals(size.toLong(), dao.metadata(3L)?.snapshotByteCount)
                assertEquals(item, dao.load(3L))
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun previousTitlelessSnapshotsWithHugeMetadataCanStillBeOpened() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, TiebaPureDatabase::class.java).build()
        try {
            val dao = database.savedThreadDao()
            val original = "老版本正文".repeat(170_000)
            val item = SavedThreadEntity(5, original, "作者", "贴吧", 123, byteArrayOf(3, 2, 1))
            dao.upsert(item)
            assertEquals(original.take(512), dao.observeAll().first().single().title)
            assertEquals(item.copy(title = original.take(512)), dao.load(5))
        } finally {
            database.close()
        }
    }

    @Test
    fun largeSnapshotSurvivesSingleBatchAndBackupReads() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, TiebaPureDatabase::class.java).build()
        try {
            val dao = database.savedThreadDao()
            // Deliberately larger than a CursorWindow, with a short final chunk.
            val blob = ByteArray(3 * 1_024 * 1_024 + 37) { ((it * 31) xor (it ushr 16)).toByte() }
            val large = SavedThreadEntity(
                threadId = 1, title = "长帖", authorName = "作者", forumName = "贴吧",
                savedAtMilliseconds = 123, snapshotBlob = blob,
                mediaMode = "Images", mediaByteCount = 1234L, newReplyCount = 21,
                lastCheckedAtMilliseconds = 150, metadataVersion = 0,
            )
            val small = large.copy(
                threadId = 2, title = "短帖", snapshotBlob = byteArrayOf(2, 3, 5),
                savedAtMilliseconds = 125, lastCheckedAtMilliseconds = null, metadataVersion = 1,
            )
            dao.upsert(large)
            dao.upsert(small)
            assertEquals(listOf(2L, 1L), dao.observeAll().first().map { it.threadId })
            assertEquals(large, dao.load(1L))
            assertEquals(small, dao.load(2L))
            assertNull(dao.load(3L))
            assertEquals(listOf(large), dao.load(listOf(1L, 3L, 1L)))
            assertEquals(emptyList<SavedThreadEntity>(), dao.load(emptyList()))
            assertEquals(listOf(large), dao.loadNeedingMetadataRepair(1))
            assertEquals(listOf(small, large), dao.loadAll())
        } finally {
            database.close()
        }
    }
}
