package dev.infinityf4p.tiebapure.feature.account

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.BrowsingHistoryEntry
import dev.infinityf4p.tiebapure.core.model.ThreadSummary
import dev.infinityf4p.tiebapure.core.model.UserSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BrowsingHistoryScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun failedDeleteKeepsSelectionAndExplainsTheFailureAboveExistingEntries() {
        val repository = HistoryRepository()
        show(repository)
        composeRule.onNodeWithText("管理").performClick()
        composeRule.onNodeWithText("历史帖子1").performClick()
        composeRule.onNodeWithText("删除").performClick()
        composeRule.onNode(hasText("删除") and hasAnyAncestor(isDialog())).performClick()
        composeRule.onNodeWithText("无法删除记录").assertIsDisplayed()
        composeRule.onNodeWithText("已选 1 条").assertIsDisplayed()
        composeRule.onNodeWithText("历史帖子1").assertIsDisplayed()
        assertEquals(listOf(setOf(1L)), repository.requests)
    }

    @Test
    fun failedReadCanResubscribeWithoutLeavingHistory() {
        val repository = HistoryRepository(failFirstRead = true)
        show(repository)
        composeRule.onNodeWithText("无法读取记录").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("历史帖子1").assertIsDisplayed()
        composeRule.onNodeWithText("无法读取记录").assertDoesNotExist()
        assertEquals(2, repository.reads)
    }

    @Test
    fun whileDeletingOnlyOneRequestOwnsTheOriginalSelection() {
        val gate = CompletableDeferred<Unit>()
        val repository = HistoryRepository(waitForDelete = gate)
        val model = show(repository)
        composeRule.runOnIdle {
            model.setSelecting(true)
            model.toggleSelection(1)
            model.removeSelected()
            model.toggleSelection(2)
            model.setSelecting(false)
            model.clear()
            model.removeSelected()
        }
        val pending = model.uiState.value
        gate.complete(Unit)
        composeRule.waitUntil { !model.uiState.value.isMutating }
        assertEquals(setOf(1L), pending.selectedThreadIds)
        assertEquals(listOf(setOf(1L)), repository.requests)
        assertEquals(setOf(1L), model.uiState.value.selectedThreadIds)
    }

    private fun show(repository: HistoryRepository): BrowsingHistoryViewModel {
        val model = composeRule.runOnUiThread { BrowsingHistoryViewModel(repository) }
        composeRule.setContent {
            TiebaPureTheme {
                BrowsingHistoryRoute(model, onBack = {}, onOpenEntry = {})
            }
        }
        composeRule.waitUntil { !model.uiState.value.isLoading }
        return model
    }

    private class HistoryRepository(
        private val failFirstRead: Boolean = false,
        private val waitForDelete: CompletableDeferred<Unit>? = null,
    ) : BrowsingHistoryRepository {
        var reads = 0
        val requests = mutableListOf<Set<Long>>()
        override val entries = flow {
            reads++
            if (failFirstRead && reads == 1) error("无法读取记录")
            emit((1L..2L).map { id ->
                BrowsingHistoryEntry(
                    ThreadSummary(
                        id = id, title = "历史帖子$id", author = UserSummary(id, "作者", "作者", ""),
                        replyCount = 0, viewCount = 0, blocks = emptyList(),
                    ),
                    1_000L,
                )
            })
        }

        override suspend fun removeEntries(threadIds: Set<Long>) {
            requests.add(threadIds)
            waitForDelete?.await()
            error("无法删除记录")
        }

        override suspend fun clear() = error("没有确认清空")
    }
}
