package dev.infinityf4p.tiebapure

import android.net.Uri
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionKind
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionTarget
import dev.infinityf4p.tiebapure.core.model.Forum
import dev.infinityf4p.tiebapure.core.model.UserRelationshipKind
import dev.infinityf4p.tiebapure.core.model.UserSummary
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppRoutesDeviceTest {
    private fun withNavigator(block: (NavHostController) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var failure: Throwable? = null
        instrumentation.runOnMainSync {
            failure = runCatching {
                val nav = NavHostController(instrumentation.targetContext)
                nav.navigatorProvider.addNavigator(ComposeNavigator())
                nav.graph = nav.createGraph(startDestination = "home") {
                    composable("home") {}
                    composable(Routes.User) {}
                    composable(Routes.Relationships) {}
                    composable(Routes.SearchPattern) {}
                    composable(Routes.Forum) {}
                    composable(Routes.Composer) {}
                }
                block(nav)
            }.exceptionOrNull()
        }
        failure?.let { throw it }
    }

    private fun NavHostController.open(route: String): NavBackStackEntry {
        navigate(route)
        return checkNotNull(currentBackStackEntry)
    }

    @Test
    fun searchUsesTheExactSharedQueryIncludingPercentSigns() = withNavigator { nav ->
        for (value in listOf("C++ 100% #1", "%2F & + %25", "贴吧 / 显卡", "null")) {
            val entry = nav.open(buildSearchRoute(value, Uri::encode))
            assertEquals(value, searchKeywordFrom(entry))
        }
        assertEquals("", searchKeywordFrom(nav.open(buildSearchRoute(null, Uri::encode))))
    }

    @Test
    fun missingForumIdentityStaysOnCurrentPageAndValidNamesArePreserved() = withNavigator { nav ->
        nav.openForum(Forum(0, "", ""))
        assertEquals("home", nav.currentDestination?.route)
        for (name in listOf("网吧", "100%/测试", "C++", "null")) {
            nav.openForum(Forum.fromName(name))
            assertEquals(name, nav.currentBackStackEntry?.arguments?.getString("forumName"))
        }
    }

    @Test
    fun unnamedUserHasAValidRelationshipRoute() = withNavigator { nav ->
        val user = UserSummary(18, "", "", "")
        val entry = nav.open(relationshipRoute(user, UserRelationshipKind.Following))
        assertEquals("用户18", userFrom(entry)?.resolvedDisplayName)
        assertEquals("Following", entry.arguments?.getString("kind"))
    }

    @Test
    fun profileNameIsDecodedExactlyOnce() = withNavigator { nav ->
        for (name in listOf("用户%20%2F", "100%", "a/b ?#&", "null")) {
            val user = UserSummary(7, name, name, "")
            assertEquals(name, userFrom(nav.open(userRoute(user)))?.resolvedDisplayName)
        }
    }

    @Test
    fun replyKeepsTheOriginalNameWhenItLooksLikeAnEscapeOrPlaceholder() = withNavigator { nav ->
        for (name in listOf("读者%20一", "-", "null")) {
            val target = ContentSubmissionTarget(
                kind = ContentSubmissionKind.SubpostReply,
                forumId = 4,
                forumName = "C++用户%2F",
                threadId = 6,
                parentPostId = 7u,
                parentFloor = 9,
                subpostId = 42u,
                replyUser = UserSummary(8, name, name, ""),
            )
            assertEquals(target, composerTargetFrom(nav.open(composerRoute(target))))
        }
    }
}
