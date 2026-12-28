package dev.infinityf4p.tiebapure

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.data.AppSettings
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionKind
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionTarget
import dev.infinityf4p.tiebapure.core.network.TiebaTransport
import java.net.UnknownHostException
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class AppNavigationDeviceTest {
    @get:Rule val rule = createComposeRule()
    private val width = mutableStateOf(360)
    private val consumed = mutableListOf<Long>()
    private lateinit var container: AppContainer
    private lateinit var navigator: NavHostController

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val client = OkHttpClient.Builder()
            .addInterceptor { throw UnknownHostException("offline.invalid") }
            .build()
        container = AppContainer(context, TiebaTransport(client))
        assertNull("These tests require an isolated guest installation", container.account.value)
    }

    @After
    fun tearDown() {
        if (::container.isInitialized) container.applicationScope.cancel()
    }

    private fun show(event: ExternalNavigationEvent? = null) {
        val pixels = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.widthPixels
        rule.setContent {
            // Keep density fixed. Resizing constraints exercises the actual
            // window class transition, even on a phone-sized test device.
            CompositionLocalProvider(LocalDensity provides Density(pixels.toFloat() / 960)) {
                Box(Modifier.requiredWidth(width.value.dp)) {
                    TiebaPureTheme {
                        val controller = rememberNavController()
                        SideEffect { navigator = controller }
                        TiebaPureApp(container, AppSettings(), event, controller) { consumed.add(it) }
                    }
                }
            }
        }
    }

    private fun click(label: String) {
        rule.onNode(hasText(label) and hasClickAction()).performClick()
    }

    private fun waitFor(label: String) {
        rule.waitForIdle()
        rule.waitUntil(6_000) { rule.onNodeWithText(label).isDisplayed() }
    }

    @Test
    fun compactGuestCanReachReadingSettingsWhileTheFeedIsOffline() {
        show()
        waitFor("无法连接贴吧，请检查网络后重试。")
        rule.onNodeWithText("offline.invalid", substring = true).assertDoesNotExist()
        click("我的")
        waitFor("未登录也可以浏览公开帖子")
        rule.onNodeWithText("设置").performScrollTo().performClick()
        waitFor("允许发帖")
        rule.onNodeWithText("允许回帖").assertIsDisplayed()
        rule.onNodeWithText("阅读设置").performScrollTo().performClick()
        waitFor("字号")
        assertEquals(emptyList<Long>(), consumed)
    }

    @Test
    fun expandingAndCollapsingTheWindowPreservesSettingsAndTheSelectedList() {
        width.value = 960
        show()
        waitFor("暂无选中内容")
        click("我的")
        waitFor("未登录也可以浏览公开帖子")
        click("设置")
        waitFor("允许发帖")
        rule.onNodeWithText("未登录也可以浏览公开帖子").assertIsDisplayed()

        for (dp in listOf(700, 360, 960)) {
            rule.runOnIdle { width.value = dp }
            waitFor("允许发帖")
            if (dp == 960) {
                rule.onNodeWithText("未登录也可以浏览公开帖子").assertIsDisplayed()
            } else {
                rule.onNodeWithText("未登录也可以浏览公开帖子").assertDoesNotExist()
            }
        }
    }

    @Test
    fun expandingWithAnOpenComposerDoesNotNavigateAnUnattachedList() {
        show()
        waitFor("无法连接贴吧，请检查网络后重试。")
        rule.runOnIdle {
            val target = ContentSubmissionTarget(ContentSubmissionKind.NewThread, 1, "测试")
            navigator.navigate(composerRoute(target))
        }
        waitFor("请先登录贴吧账号")
        rule.runOnIdle { width.value = 960 }
        waitFor("请先登录贴吧账号")
        rule.runOnIdle { check(navigator.popBackStack()) }
        waitFor("暂无选中内容")
        waitFor("无法连接贴吧，请检查网络后重试。")
    }

    @Test
    fun coldStartRendersTheSharedQueryExactlyOnceAcrossWidthChanges() {
        val query = "C++ 100% #1 %2F"
        show(ExternalNavigationEvent(9, ExternalNavigationDestination.Search(query)))
        waitFor(query)
        rule.runOnIdle { width.value = 960 }
        waitFor(query)
        rule.runOnIdle { width.value = 360 }
        waitFor(query)
        rule.runOnIdle { assertEquals(listOf(9L), consumed) }
    }
}
