package dev.infinityf4p.tiebapure

import dev.infinityf4p.tiebapure.core.data.AppSettings
import dev.infinityf4p.tiebapure.core.model.Account
import java.util.TimeZone
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AutomaticSignPolicyTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun disablingAutomaticSignCancelsTheRemainingQueue() = runTest {
        val account = MutableStateFlow<Account?>(
            Account("fixture", "name", "display", "", "sample", "sample", tbs = "test"),
        )
        val settings = MutableStateFlow(AppSettings(autoSignEnabled = true))
        val attempts = mutableListOf<String>()
        val job = launch {
            collectAutomaticSign(account, settings) {
                attempts += "first"
                delay(350)
                attempts += "second"
            }
        }
        try {
            runCurrent()
            assertEquals(listOf("first"), attempts)
            settings.value = settings.value.copy(autoSignEnabled = false)
            runCurrent()
            delay(500)
            assertEquals(listOf("first"), attempts)
        } finally {
            job.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun switchingLoginStopsOldWorkAndCosmeticChangesDoNotRestartIt() = runTest {
        val first = Account("first", "name", "display", "", "sample", "sample", tbs = "test")
        val account = MutableStateFlow<Account?>(first)
        val settings = MutableStateFlow(AppSettings(autoSignEnabled = true))
        val attempts = mutableListOf<String>()
        val job = launch {
            collectAutomaticSign(account, settings) { current ->
                attempts += current.id
                delay(350)
                attempts += "completed-" + current.id
            }
        }
        try {
            runCurrent()
            account.value = first.copy(displayName = "new name")
            settings.value = settings.value.copy(likingEnabled = true)
            runCurrent()
            account.value = first.copy(uid = "second")
            delay(500)
            assertEquals(listOf("first", "second", "completed-second"), attempts)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun dayStampUsesTheUsersLocalCalendarDay() {
        val previous = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            assertEquals("2026-08-13", automaticSignDayStamp(1_786_550_400_000L))
            assertEquals("v2:2026-08-13", automaticSignCompletionMarker(1_786_550_400_000L))
        } finally {
            TimeZone.setDefault(previous)
        }
    }

    @Test
    fun signRunMessageListsFailedAndUnknownForums() {
        assertEquals(
            """
                签到完成：成功 73 个，已签到 4 个，失败 2 个，待确认 1 个，请先刷新后再决定是否重试。
                失败贴吧：同济大学吧、f1吧。
                待确认贴吧：Android吧。
            """.trimIndent(),
            forumSignRunMessage(
                succeeded = 73,
                alreadySigned = 4,
                failedForumNames = listOf("同济大学吧", "f1吧"),
                outcomeUnknownForumNames = listOf("Android吧"),
            ),
        )
    }
}
