package dev.infinityf4p.tiebapure.core.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowsingHistoryDaoTest {
    @Test
    fun abortingOneDeleteKeepsEverySelectedRecordUntilTheNextAttempt() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, TiebaPureDatabase::class.java).build()
        try {
            val dao = db.browsingHistoryDao()
            for (id in 1L..3L) dao.upsert(BrowsingHistoryEntity(id, "帖子$id", "作者", "贴吧", id))
            db.openHelper.writableDatabase.execSQL(
                """CREATE TRIGGER block_second BEFORE DELETE ON browsing_history
                   WHEN OLD.thread_id = 2 BEGIN SELECT RAISE(ABORT, 'test failure'); END""",
            )
            val selection = setOf(1L, 2L)
            val failure = runCatching { dao.removeEntries(selection) }.exceptionOrNull()
            assertTrue(failure.toString(), failure?.message.orEmpty().contains("test failure"))
            assertEquals(listOf(3L, 2L, 1L), dao.observeAll().first().map { it.threadId })
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER block_second")
            dao.removeEntries(selection)
            assertEquals(listOf(3L), dao.observeAll().first().map { it.threadId })
        } finally {
            db.close()
        }
    }
}
