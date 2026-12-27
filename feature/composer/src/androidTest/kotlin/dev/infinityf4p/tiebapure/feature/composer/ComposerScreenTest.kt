package dev.infinityf4p.tiebapure.feature.composer

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.infinityf4p.tiebapure.core.designsystem.TiebaPureTheme
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionKind
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionTarget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ComposerScreenTest {
    @get:Rule val ui = createComposeRule()
    private val reply = ComposerUiState(
        target = ContentSubmissionTarget(ContentSubmissionKind.ThreadReply, 1, "测试", threadId = 11),
        body = "回复正文",
    )
    private val events = mutableListOf<String>()

    private fun show(initial: ComposerUiState, enabled: Boolean = true) {
        val model = mutableStateOf(initial)
        ui.setContent {
            TiebaPureTheme {
                ContentComposerScreen(
                    state = model.value,
                    submissionCapability = ComposerSubmissionCapability.fromSettings(initial.target.kind, enabled),
                    onTitleChange = {}, onBodyChange = {}, onPickImages = {}, onRemoveImage = {},
                    onSaveDraft = { events.add("save") }, onSaveDraftAndClose = { events.add("save-close") },
                    onRestoreDraft = {}, onDeleteDraft = {},
                    onSend = { events.add("send") }, onConfirmRisk = { events.add("confirm") },
                    onDismissRisk = { model.value = model.value.copy(showRiskConfirmation = false) },
                    onConfirmOutcomeChecked = { events.add("checked") },
                    onDismissError = { model.value = model.value.copy(submission = ComposerSubmissionState.Idle) },
                    onAcknowledgeDraftCleanupWarning = {}, onCancel = { events.add("cancel") },
                )
            }
        }
    }

    @Test fun disabledReplyKeepsDraftControlsAndExplainsHowToEnableSending() {
        show(reply, enabled = false)
        ui.onNodeWithTag("composer-send").assertIsNotEnabled()
        ui.onNodeWithText("请先在设置中开启允许回帖。").assertIsDisplayed()
        ui.onNodeWithText("存草稿").performClick()
        ui.onNodeWithContentDescription("取消").performClick()
        ui.onNodeWithText("保存草稿并关闭").performClick()
        ui.runOnIdle { assertEquals(listOf("save", "save-close"), events) }
    }

    @Test fun cancellingConfirmationDoesNotSend() {
        show(reply.copy(showRiskConfirmation = true))
        ui.onNodeWithText("实验性发布功能").assertIsDisplayed()
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithTag("composer-send").assertIsEnabled()
        ui.runOnIdle { assertEquals(emptyList<String>(), events) }
    }

    @Test fun definitiveFailureCanBeDismissedAndRetriedManually() {
        show(reply.copy(submission = ComposerSubmissionState.Failed("已拒绝")))
        ui.onNodeWithText("无法继续").assertIsDisplayed()
        ui.onNodeWithText("好").performClick()
        ui.onNodeWithTag("composer-send").assertIsEnabled().performClick()
        ui.runOnIdle { assertEquals(listOf("send"), events) }
    }

    @Test fun unknownOutcomeRequiresCheckingAndDoesNotTriggerAnotherSend() {
        show(reply.copy(submission = ComposerSubmissionState.OutcomeUnknown("请求中断")))
        ui.onNodeWithText("发送结果无法确认").assertIsDisplayed()
        ui.onNodeWithText("已刷新核对").performClick()
        ui.runOnIdle { assertEquals(listOf("checked"), events) }
    }

    @Test fun sendingBlocksExitAndDraftActions() {
        show(reply.copy(submission = ComposerSubmissionState.Sending))
        ui.onNodeWithContentDescription("取消").assertIsNotEnabled()
        ui.onNodeWithText("存草稿").assertIsNotEnabled()
        ui.onNodeWithTag("composer-send").assertIsNotEnabled()
    }
}
