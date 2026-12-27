package dev.infinityf4p.tiebapure

import dev.infinityf4p.tiebapure.core.data.AccountRepository
import dev.infinityf4p.tiebapure.core.model.Account
import dev.infinityf4p.tiebapure.core.model.MessageKind
import dev.infinityf4p.tiebapure.core.model.UserRelationshipKind
import dev.infinityf4p.tiebapure.core.network.TiebaApiException
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SessionExpirationTest {
    @Test
    fun coordinatorLogsOutCurrentSessionOnceAndPublishesNotice() = runTest {
        val account = account("current", "bduss-a")
        var current: Account? = account
        var loggedOutAccount: Account? = null
        var logoutCount = 0
        val coordinator = SessionExpirationCoordinator(
            currentAccount = { current },
            logOut = {
                loggedOutAccount = it
                logoutCount += 1
                current = null
                true
            },
        )

        coordinator.report(account)
        coordinator.report(account)

        assertEquals(1, logoutCount)
        assertEquals(account, loggedOutAccount)
        assertNull(current)
        assertNotNull(coordinator.notice.value)
    }

    @Test
    fun staleSessionReportDoesNotLogOutNewAccount() = runTest {
        val old = account("same-user", "old-bduss")
        val current = account("same-user", "new-bduss")
        var logoutCount = 0
        val coordinator = SessionExpirationCoordinator(
            currentAccount = { current },
            logOut = {
                logoutCount += 1
                true
            },
        )

        coordinator.report(old)

        assertEquals(0, logoutCount)
        assertNull(coordinator.notice.value)
    }

    @Test
    fun failedLogoutDoesNotClaimSuccessAndAnotherReportCanRetry() = runTest {
        val expired = account("user", "old")
        var current: Account? = expired
        var attempts = 0
        val coordinator = SessionExpirationCoordinator(
            currentAccount = { current },
            logOut = {
                if (++attempts == 1) throw IOException("failed to persist")
                current = null
                true
            },
        )
        coordinator.report(expired)
        assertFalse(checkNotNull(coordinator.notice.value).message.contains("已清除"))
        coordinator.dismissNotice()
        coordinator.report(expired)
        assertEquals(2, attempts)
        assertNull(current)
        assertNotNull(coordinator.notice.value)
    }

    @Test
    fun duplicateReportsCoalesceButReloginWithSameIdentityCanExpireAgain() = runTest {
        val expired = account("user", "same")
        var current: Account? = expired
        var count = 0
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val coordinator = SessionExpirationCoordinator(
            currentAccount = { current },
            logOut = {
                count++
                started.complete(Unit)
                finish.await()
                current = null
                true
            },
        )
        val first = async { coordinator.report(expired) }
        started.await()
        coordinator.report(expired)
        finish.complete(Unit)
        first.await()
        assertEquals(1, count)
        coordinator.dismissNotice()
        current = expired
        coordinator.report(expired)
        assertEquals(2, count)
        assertNotNull(coordinator.notice.value)
    }

    @Test
    fun accountSwitchBeforeLogoutCommitDoesNotShowAFalseNotice() = runTest {
        val expired = account("user", "old")
        var current = expired
        val coordinator = SessionExpirationCoordinator(
            currentAccount = { current },
            logOut = {
                current = account("user", "new")
                false
            },
        )
        coordinator.report(expired)
        assertNull(coordinator.notice.value)
    }

    @Test
    fun repositoryReportsOnlyExplicitSessionExpiration() = runTest {
        val account = account("current", "bduss-a")
        var reports = 0
        val expired = throwingAccountRepository(
            TiebaApiException.SessionExpired(4, "expired"),
        ).monitorSessions { reports += 1 }

        runCatching { expired.followedForums(account) }
        assertEquals(1, reports)

        val offline = throwingAccountRepository(IOException("offline"))
            .monitorSessions { reports += 1 }
        runCatching { offline.followedForums(account) }
        assertEquals(1, reports)
    }

    private fun throwingAccountRepository(failure: Throwable) = object : AccountRepository {
        override suspend fun followedForums(account: Account) = throw failure
        override suspend fun relationships(
            account: Account?,
            userId: Long,
            kind: UserRelationshipKind,
            page: Int,
        ) = error("unused")
        override suspend fun messages(account: Account, kind: MessageKind, page: Int) = error("unused")
        override suspend fun threadFavorites(account: Account, page: Int) = error("unused")
        override suspend fun resolveForumId(forumName: String) = error("unused")
        override suspend fun forumMembership(account: Account, forumId: Long) = error("unused")
    }

    private fun account(uid: String, bduss: String) = Account(
        uid = uid,
        name = "name",
        displayName = "display",
        portrait = "",
        bduss = bduss,
        stoken = "stoken-$bduss",
        tbs = "tbs",
    )
}
