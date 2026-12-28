package dev.infinityf4p.tiebapure.feature.account

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ThreadFavoritesScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun aFullyFilteredPageCanStillLoadLaterFavorites() {
        var next = 0
        show(ThreadFavoritesUiState(isLoggedIn = true, hasMore = true, nextPage = 2)) { next++ }
        composeRule.onNodeWithText("加载更多收藏").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, next) }
    }

    @Test fun lastEmptyPageDoesNotOfferToLoadForever() {
        show(ThreadFavoritesUiState(isLoggedIn = true, hasMore = false, nextPage = 3))
        composeRule.onNodeWithText("暂无帖子收藏").assertIsDisplayed()
        composeRule.onNodeWithText("加载更多收藏").assertDoesNotExist()
    }

    private fun show(state: ThreadFavoritesUiState, loadMore: () -> Unit = {}) {
        composeRule.setContent {
            TiebaPureTheme {
                ThreadFavoritesScreen(
                    state = state,
                    onBack = {},
                    onLogin = {},
                    onOpenFavorite = {},
                    onSearchTextChange = {},
                    onFilterChange = {},
                    onSetSelecting = {},
                    onToggleSelection = {},
                    onRetry = {},
                    onLoadMore = loadMore,
                    onRemoveSelected = {},
                )
            }
        }
    }
}
