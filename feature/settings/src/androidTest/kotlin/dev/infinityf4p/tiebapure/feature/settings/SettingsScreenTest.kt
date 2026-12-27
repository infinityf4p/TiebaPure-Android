package dev.infinityf4p.tiebapure.feature.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.BlocklistEntry
import dev.infinityf4p.tiebapure.core.model.BlocklistEntryKind
import dev.infinityf4p.tiebapure.core.model.ReaderFontFamily
import dev.infinityf4p.tiebapure.core.model.ReadingPreferences
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SettingsScreenTest {
    @get:Rule val ui = createComposeRule()

    @Test fun writeSwitchesExposeIndependentStatesAndToggleFromTheLabel() {
        val values = mutableStateOf(SettingsValues())
        ui.setContent {
            TiebaPureTheme {
                SettingsScreen(
                    SettingsUiState(settings = values.value),
                    onAppearanceChange = {},
                    onPostingEnabledChange = { values.value = values.value.copy(postingEnabled = it) },
                    onReplyingEnabledChange = { values.value = values.value.copy(replyingEnabled = it) },
                    onLikingEnabledChange = { values.value = values.value.copy(likingEnabled = it) },
                    onAutoSignEnabledChange = {}, onSignNow = {}, onOpen = {}, onLogout = {},
                )
            }
        }
        ui.onNodeWithText("允许回帖").assertIsOff().performClick()
        ui.onNodeWithText("允许回帖").assertIsOn()
        ui.onNodeWithText("允许发帖").assertIsOff().performClick()
        ui.onNodeWithText("允许点赞").assertIsOff()
        ui.onNodeWithText("允许回帖").performClick().assertIsOff()
        ui.onNodeWithText("允许发帖").assertIsOn()
        ui.onNodeWithText("自动签到").assertDoesNotExist()
    }

    @Test fun readerFontAnnouncesTheSelectedChoice() {
        val value = mutableStateOf(ReadingPreferences())
        ui.setContent {
            TiebaPureTheme { ReadingSettingsScreen(value.value, onChange = { value.value = it }) }
        }
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("衬线"))
        ui.onNodeWithText("衬线").performClick().assertIsSelected()
        ui.runOnIdle { assertEquals(ReaderFontFamily.Serif, value.value.fontFamily) }
    }

    @Test fun clearingKeywordFiltersRequiresConfirmationAndLeavesOtherKindsAlone() {
        val clears = mutableListOf<BlocklistEntryKind>()
        ui.setContent {
            TiebaPureTheme {
                BlocklistSettingsScreen(
                    entries = listOf(BlocklistEntry(BlocklistEntryKind.Keyword, "过滤词")),
                    onAdd = {}, onRemove = {}, onClear = { clears.add(it) },
                )
            }
        }
        ui.onNodeWithText("清空").performClick()
        ui.onNodeWithText("清空关键词屏蔽？").assertIsDisplayed()
        ui.onNodeWithText("取消").performClick()
        ui.runOnIdle { assertEquals(emptyList<BlocklistEntryKind>(), clears) }
        ui.onNodeWithText("清空").performClick()
        ui.onNode(hasText("清空") and hasAnyAncestor(isDialog())).performClick()
        ui.runOnIdle { assertEquals(listOf(BlocklistEntryKind.Keyword), clears) }
    }
}
