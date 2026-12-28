package dev.infinityf4p.tiebapure.core.network

import dev.infinityf4p.tiebapure.core.model.Account
import dev.infinityf4p.tiebapure.core.model.AccountThreadFavoritesPage
import dev.infinityf4p.tiebapure.core.model.BaiduWebCredentials
import dev.infinityf4p.tiebapure.core.model.Forum
import dev.infinityf4p.tiebapure.core.model.ForumMembership
import dev.infinityf4p.tiebapure.core.model.MessageKind
import dev.infinityf4p.tiebapure.core.model.MessagePage
import dev.infinityf4p.tiebapure.core.model.UserRelationshipKind
import dev.infinityf4p.tiebapure.core.model.UserRelationshipPage
import java.util.concurrent.CancellationException

interface TiebaAuthenticationService {
    suspend fun validateLogin(credentials: BaiduWebCredentials): Account
}

interface TiebaAccountReadService {
    suspend fun followedForums(account: Account): List<Forum>
    suspend fun relationships(
        account: Account?,
        userId: Long,
        kind: UserRelationshipKind,
        page: Int,
    ): UserRelationshipPage
    suspend fun messages(account: Account, kind: MessageKind, page: Int): MessagePage
    suspend fun threadFavorites(account: Account, page: Int): AccountThreadFavoritesPage
    suspend fun resolveForumId(forumName: String): Long
    suspend fun forumMembership(account: Account, forumId: Long): ForumMembership
}

interface TiebaSessionService {
    suspend fun refreshedClientTbs(account: Account, allowsStoredFallback: Boolean = true): String
    suspend fun strictlyRefreshedPostingTbs(account: Account): String
}

class DefaultTiebaAccountService(
    private val transport: TiebaTransport,
    private val requestBuilder: TiebaRequestBuilder,
    private val clock: EpochMillisecondsClock = EpochMillisecondsClock.System,
) : TiebaAuthenticationService, TiebaAccountReadService, TiebaSessionService {
    override suspend fun validateLogin(credentials: BaiduWebCredentials): Account {
        validateCredentials(credentials)
        val login = runCatchingPreservingCancellation {
            TiebaAccountJsonMapper.clientLogin(transport.text(TiebaAuthRequestFactory.login(
                credentials.bduss, credentials.stoken, credentials.baiduId, requestBuilder, clock.now(),
            )))
        }.getOrNull()?.takeIf { it.canSupplyIdentity }
        val nickname = runCatchingPreservingCancellation {
            TiebaAccountJsonMapper.nickname(transport.text(TiebaAuthRequestFactory.initNickname(
                credentials.bduss, credentials.stoken, credentials.baiduId, requestBuilder, clock.now(),
            )))
        }
        login?.let { client ->
            if (client.uid.isNotBlank() && client.tbs.isNotBlank()) {
                val displayName = nickname.getOrNull().orEmpty().ifBlank { client.name }.ifBlank { client.uid }
                return Account(
                    uid = client.uid,
                    name = client.name.ifBlank { displayName },
                    displayName = displayName,
                    portrait = client.portrait,
                    bduss = credentials.bduss,
                    stoken = credentials.stoken,
                    baiduId = credentials.baiduId,
                    tbs = client.tbs.trim(),
                )
            }
        }

        val provisional = Account(
            uid = "", name = "", displayName = "", portrait = "",
            bduss = credentials.bduss, stoken = credentials.stoken,
            baiduId = credentials.baiduId, tbs = "",
        )
        val web = TiebaAccountJsonMapper.webIdentity(
            transport.text(TiebaAuthRequestFactory.webMyInfo(provisional, requestBuilder)),
        )
        val tbs = login?.tbs?.trim().orEmpty().ifBlank { web.tbs.trim() }
        if (web.code != 0 || web.isLogin == false || (web.uid.toLongOrNull() ?: 0L) <= 0 || tbs.isBlank()) {
            throw TiebaAuthenticationException.MissingAccountInfo
        }
        val name = web.name.ifBlank { web.displayName }.ifBlank { web.uid }
        return Account(
            web.uid, name, web.displayName.ifBlank { name }, web.portrait,
            credentials.bduss, credentials.stoken, credentials.baiduId, tbs,
        )
    }

    override suspend fun followedForums(account: Account): List<Forum> {
        val forums = linkedMapOf<Long, Forum>()
        var page = 1
        while (true) {
            val result = TiebaAccountJsonMapper.followedForums(
                transport.text(TiebaReadRequestFactory.followedForums(account, page, requestBuilder)),
            )
            val previousSize = forums.size
            result.forums.forEach { forums.putIfAbsent(it.id, it) }
            if (!result.hasMore) return forums.values.toList()
            if (forums.size == previousSize) {
                throw TiebaNetworkException.Decode(
                    IllegalStateException("Followed forum pagination made no progress on page $page"),
                )
            }
            page += 1
        }
    }

    override suspend fun relationships(
        account: Account?, userId: Long, kind: UserRelationshipKind, page: Int,
    ): UserRelationshipPage = TiebaAccountJsonMapper.relationships(
        transport.text(TiebaReadRequestFactory.relationships(account, userId, page, kind, requestBuilder)),
        kind,
        page,
    )

    override suspend fun messages(account: Account, kind: MessageKind, page: Int): MessagePage {
        require(kind != MessageKind.Agree) { "贴吧当前只提供回复和提及消息列表" }
        return TiebaAccountJsonMapper.messages(
            transport.text(TiebaReadRequestFactory.messages(account, page, kind == MessageKind.Mention, requestBuilder)),
            kind,
            page,
        )
    }

    override suspend fun threadFavorites(account: Account, page: Int): AccountThreadFavoritesPage =
        TiebaAccountJsonMapper.favorites(
            transport.text(TiebaReadRequestFactory.threadStore(account, page, requestBuilder)),
            page,
        )

    override suspend fun resolveForumId(forumName: String): Long = TiebaAccountJsonMapper.forumId(
        transport.text(TiebaReadRequestFactory.resolveForumId(forumName, requestBuilder)),
    )

    override suspend fun forumMembership(account: Account, forumId: Long): ForumMembership =
        TiebaAccountJsonMapper.membership(
            transport.text(TiebaReadRequestFactory.forumMembership(account, forumId, requestBuilder)),
            forumId,
        )

    override suspend fun refreshedClientTbs(account: Account, allowsStoredFallback: Boolean): String {
        val clientFailure = try {
            val response = TiebaAccountJsonMapper.clientLogin(transport.text(TiebaAuthRequestFactory.login(
                account.bduss, account.stoken, account.baiduId, requestBuilder, clock.now(),
            )))
            TiebaResponseValidator.validate(response.code ?: 0, response.message)
            if (response.canSupplyIdentity && response.tbs.isNotBlank()) return response.tbs.trim()
            TiebaMutationException.MissingTbs
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            error
        }

        val webFailure = try {
            val web = TiebaAccountJsonMapper.webIdentity(
                transport.text(TiebaAuthRequestFactory.webMyInfo(account, requestBuilder)),
            )
            if (web.isLogin == false) throw TiebaApiException.SessionExpired(4, "网页登录状态已失效")
            TiebaResponseValidator.validate(web.code, web.message)
            if (web.tbs.isNotBlank()) return web.tbs.trim()
            TiebaMutationException.MissingTbs
        } catch (error: CancellationException) {
            throw error
        } catch (error: TiebaApiException.SessionExpired) {
            throw error
        } catch (error: Exception) {
            error
        }

        if (allowsStoredFallback && account.tbs.isNotBlank()) return account.tbs.trim()
        throw if (clientFailure == TiebaMutationException.MissingTbs) webFailure else clientFailure
    }

    override suspend fun strictlyRefreshedPostingTbs(account: Account): String {
        // Posting needs a fresh result for this account. Never fall back to a
        // stored value or retry the eventual submission if its outcome is unknown.
        if (account.bduss.isBlank() || account.stoken.isBlank()) throw ContentSubmissionException.SessionExpired
        val request = TiebaAuthRequestFactory.postingLogin(account, requestBuilder)
        val login = TiebaAccountJsonMapper.clientLogin(transport.text(request))
        TiebaResponseValidator.validate(login.code ?: 0, login.message)
        if (!login.canSupplyIdentity || (login.uid.isNotEmpty() && login.uid != account.uid)) {
            throw ContentSubmissionException.SessionExpired
        }
        return login.tbs.trim().ifEmpty { throw TiebaMutationException.MissingTbs }
    }

    private fun validateCredentials(credentials: BaiduWebCredentials) {
        if (credentials.bduss.isBlank() || credentials.stoken.isBlank()) {
            throw TiebaAuthenticationException.InvalidCredentials
        }
        try {
            TiebaHeaderPolicy.requireSafeCookieValue("BDUSS", credentials.bduss)
            TiebaHeaderPolicy.requireSafeCookieValue("STOKEN", credentials.stoken)
            credentials.baiduId?.takeIf(String::isNotBlank)?.let {
                TiebaHeaderPolicy.requireSafeCookieValue("BAIDUID", it)
            }
        } catch (_: TiebaNetworkException.InvalidRequest) {
            throw TiebaAuthenticationException.InvalidCredentials
        }
    }

    private suspend fun <T> runCatchingPreservingCancellation(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        Result.failure(error)
    }
}
