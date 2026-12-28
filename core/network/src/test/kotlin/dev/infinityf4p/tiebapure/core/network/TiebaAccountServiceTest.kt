package dev.infinityf4p.tiebapure.core.network

import dev.infinityf4p.tiebapure.core.model.BaiduWebCredentials
import dev.infinityf4p.tiebapure.core.model.MessageKind
import dev.infinityf4p.tiebapure.core.model.UserRelationshipKind
import java.net.URLDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient

class TiebaAccountServiceTest {
    @Test
    fun postingPreflightUsesAFreshTokenForTheActiveAccount() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        server.enqueue(MockResponse.Builder().body(
            """{"error_code":"0","user":{"id":"42"},"anti":{"tbs":" new-token "}}""",
        ).build())
        assertEquals("new-token", runBlocking { service.strictlyRefreshedPostingTbs(testAccount()) })
        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("/c/s/login", request.url.encodedPath)
        assertEquals("bduss", request.formFields()["bdusstoken"])
    }

    @Test
    fun postingPreflightNeverSubstitutesACachedOrDifferentAccountsToken() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        fun refresh(body: String) = runBlocking {
            server.enqueue(MockResponse.Builder().body(body).build())
            service.strictlyRefreshedPostingTbs(testAccount())
        }
        assertFailsWith<ContentSubmissionException.SessionExpired> {
            refresh("""{"error_code":0,"user":{"id":"999"},"anti":{"tbs":"not-mine"}}""")
        }
        assertFailsWith<TiebaApiException.SessionExpired> {
            refresh("""{"error_code":110001,"anti":{"tbs":"expired"}}""")
        }
        assertFailsWith<TiebaMutationException.MissingTbs> {
            refresh("""{"error_code":0,"anti":{"tbs":"  "}}""")
        }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun postingPreflightRejectsCleartextDowngradesBeforeSendingAnythingElse() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        server.enqueue(MockResponse.Builder().code(301).addHeader(
            "Location", "http://tieba.baidu.com/dc/common/tbs",
        ).build())
        assertFailsWith<TiebaNetworkException.UnsafeRedirect> {
            runBlocking { service.strictlyRefreshedPostingTbs(testAccount()) }
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun incompleteMembershipCannotBeMistakenForAnAlreadyFollowedForum() {
        for (data in listOf("null", "{}", """{"user_forum_info":{}}""")) {
            assertFailsWith<TiebaNetworkException.Decode> {
                TiebaAccountJsonMapper.membership("""{"error_code":0,"data":$data}""", 42)
            }
        }
        for (flag in 0..1) {
            val response = """{"error_code":0,"data":{"user_forum_info":{"is_follow":"$flag"}}}"""
            assertEquals(flag == 1, TiebaAccountJsonMapper.membership(response, 42).isFollowed)
        }
    }

    @Test
    fun missingPageDoesNotInventMoreMessagesOrFollowers() {
        val response = """{"error_code":0,"reply_list":[{"thread_id":42}],"user_list":[{"id":7}]}"""
        val messages = TiebaAccountJsonMapper.messages(response, MessageKind.Reply, 3)
        val followers = TiebaAccountJsonMapper.relationships(response, UserRelationshipKind.Followers, 3)
        assertEquals(42L, messages.messages.single().threadId)
        assertEquals(7L, followers.users.single().id)
        assertEquals(3, messages.currentPage)
        assertEquals(3, followers.currentPage)
        assertFalse(messages.hasMore)
        assertFalse(followers.hasMore)
    }

    @Test
    fun accountPaginationRespectsTheRequestedPageAndStopsAtTheProtocolLimit() {
        for (page in listOf(1, Int.MAX_VALUE)) {
            val body = """{"error_code":0,"pn":$page,"has_more":1,"page":{"current_page":$page,"has_more":1}}"""
            val messages = TiebaAccountJsonMapper.messages(body, MessageKind.Mention, 3)
            assertEquals(maxOf(3, page), messages.currentPage)
            assertEquals(page != Int.MAX_VALUE, messages.hasMore)
            for (kind in UserRelationshipKind.entries) {
                val users = TiebaAccountJsonMapper.relationships(body, kind, 3)
                assertEquals(maxOf(3, page), users.currentPage)
                assertEquals(page != Int.MAX_VALUE, users.hasMore)
            }
        }
    }

    @Test
    fun followedForumsLoadsEveryPageAndDeduplicatesForums() = withServer { server, client ->
        server.enqueue(MockResponse.Builder().body(
            """{"error_code":"0","has_more":"1","forum_list":{"non-gconforum":[{"id":"1","name":"first","avatar":"http://example.com/first.png"}],"gconforum":[{"id":"2","name":"circle"}]}}""",
        ).build())
        server.enqueue(MockResponse.Builder().body(
            """{"error_code":"0","has_more":"0","forum_list":{"non-gconforum":[{"id":"2","name":"circle"},{"id":"3","name":"last"}],"gconforum":[]}}""",
        ).build())
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())

        val forums = runBlocking { service.followedForums(testAccount()) }

        assertEquals(listOf(1L, 2L, 3L), forums.map { it.id })
        assertEquals(listOf("first", "circle", "last"), forums.map { it.name })
        assertEquals("https://example.com/first.png", forums.first().avatarUrl)
        assertEquals(2, server.requestCount)
        val requests = List(2) { server.takeRequest() }
        assertEquals(
            listOf("/c/f/forum/like", "/c/f/forum/like"),
            requests.map { it.url.encodedPath },
        )
        assertEquals(listOf("1", "2"), requests.map { it.formFields()["page_no"] })
    }

    @Test
    fun followedForumsDoesNotReturnPartialResultsWhenLaterPageFails() = withServer { server, client ->
        server.enqueue(MockResponse.Builder().body(
            """{"error_code":"0","has_more":"1","forum_list":{"non-gconforum":[{"id":"1","name":"first"}]}}""",
        ).build())
        server.enqueue(MockResponse.Builder().body("not-json").build())
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())

        assertFailsWith<TiebaNetworkException.Decode> {
            runBlocking { service.followedForums(testAccount()) }
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun loginCombinesClientIdentityAndInitializedNickname() = withServer { server, client ->
        server.enqueue(MockResponse.Builder().body(
            """{"error_code":"0","user":{"id":"42","name":"raw","portrait":"p"},"anti":{"tbs":"fresh"}}""",
        ).build())
        server.enqueue(MockResponse.Builder().body(
            """{"user_info":{"name_show":"显示名"}}""",
        ).build())

        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        val account = runBlocking { service.validateLogin(BaiduWebCredentials("BDUSS", "STOKEN", "BAIDUID")) }

        assertEquals("42", account.uid)
        assertEquals("显示名", account.displayName)
        assertEquals("fresh", account.tbs)
        assertEquals(listOf("/c/s/login", "/c/s/initNickname"), listOf(
            server.takeRequest().url.encodedPath,
            server.takeRequest().url.encodedPath,
        ))
    }

    @Test
    fun loginFallsBackToWebIdentityWhenClientResponsesAreIncomplete() = withServer { server, client ->
        server.enqueue(MockResponse.Builder().body("{}").build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        server.enqueue(MockResponse.Builder().body(
            """{"data":{"uid":"84","name":"web","name_show":"网页用户","portrait":"pw","tbs":"wt","is_login":"1"}}""",
        ).build())

        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        val account = runBlocking { service.validateLogin(BaiduWebCredentials("BDUSS", "STOKEN")) }

        assertEquals("84", account.uid)
        assertEquals("网页用户", account.displayName)
        assertEquals("/mo/q/newmoindex", server.takeRequest().let { server.takeRequest(); server.takeRequest() }.url.encodedPath)
    }

    @Test
    fun loginDataIsRedactedInDiagnostics() {
        val client = TiebaAccountJsonMapper.clientLogin("""{"anti":{"tbs":"fixture-secret"}}""")
        val web = TiebaAccountJsonMapper.webIdentity("""{"data":{"tbs":"fixture-secret"}}""")
        assertEquals("ClientLogin(redacted)", client.toString())
        assertEquals("WebIdentity(redacted)", web.toString())
    }

    @Test
    fun successfulTokenOnlyResponseRemainsUsableWithVerifiedWebIdentity() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        server.enqueue(MockResponse.Builder().body("""{"error_code":"0","anti":{"tbs":" client "}}""").build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        server.enqueue(MockResponse.Builder().body(
            """{"no":"0","data":{"uid":"84","is_login":true,"tbs":"web"}}""",
        ).build())
        val account = runBlocking { service.validateLogin(BaiduWebCredentials("BDUSS", "STOKEN")) }
        assertEquals("84", account.uid)
        assertEquals("client", account.tbs)
    }

    @Test
    fun rejectedClientPayloadCannotSupplyIdentityOrFallbackToken() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        for (payload in listOf(
            """{"error_code":110001,"user":{"id":42},"anti":{"tbs":"stale"}}""",
            """{"error_code":"invalid","user":{"id":42},"anti":{"tbs":"stale"}}""",
            """{"error_code":0,"user":{"id":"0"},"anti":{"tbs":"stale"}}""",
        )) {
            server.enqueue(MockResponse.Builder().body(payload).build())
            server.enqueue(MockResponse.Builder().body("{}").build())
            server.enqueue(MockResponse.Builder().body(
                """{"no":"0","data":{"uid":"84","tbs":" fresh ","is_login":"1"}}""",
            ).build())
            val account = runBlocking { service.validateLogin(BaiduWebCredentials("BDUSS", "STOKEN")) }
            assertEquals("84", account.uid)
            assertEquals("fresh", account.tbs)
        }
    }

    @Test
    fun webIdentityRequiresAUsableUserAndNoExplicitFailure() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        for (payload in listOf(
            """{"no":4,"data":{"uid":"42","tbs":"stale","is_login":true}}""",
            """{"no":0,"data":{"uid":"42","tbs":"stale","is_login":"false "}}""",
            """{"no":0,"data":{"uid":"-1","tbs":"stale","is_login":true}}""",
        )) {
            server.enqueue(MockResponse.Builder().body("{}").build())
            server.enqueue(MockResponse.Builder().body("{}").build())
            server.enqueue(MockResponse.Builder().body(payload).build())
            assertFailsWith<TiebaAuthenticationException.MissingAccountInfo> {
                runBlocking { service.validateLogin(BaiduWebCredentials("BDUSS", "STOKEN")) }
            }
        }
    }

    @Test
    fun confirmedWebSessionCanRecoverARejectedClientButLogoutAlwaysStopsRefresh() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())
        val clientResponse = """{"error_code":110001,"anti":{"tbs":"stale"}}"""
        server.enqueue(MockResponse.Builder().body(clientResponse).build())
        server.enqueue(MockResponse.Builder().body(
            """{"data":{"is_login":true,"tbs":"fresh"}}""",
        ).build())
        assertEquals("fresh", runBlocking { service.refreshedClientTbs(testAccount()) })
        server.enqueue(MockResponse.Builder().body(clientResponse).build())
        server.enqueue(MockResponse.Builder().body(
            """{"data":{"is_login":" false ","tbs":"stale"}}""",
        ).build())
        assertFailsWith<TiebaApiException.SessionExpired> {
            runBlocking { service.refreshedClientTbs(testAccount()) }
        }
    }

    @Test
    fun unsafeCookieIsRejectedBeforeNetwork() = withServer { server, client ->
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())

        assertFailsWith<TiebaAuthenticationException.InvalidCredentials> {
            runBlocking { service.validateLogin(BaiduWebCredentials("bad;cookie", "token")) }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun accountFeedsDecodeFlexibleShapes() = withServer { server, client ->
        server.enqueue(MockResponse.Builder().body(
            """{"error_code":"0","follow_list":[{"id":"7","name":"raw","name_show":"用户","portrait":"p?x=1"}],"pn":"2","total_follow_num":"9","has_more":"1"}""",
        ).build())
        server.enqueue(MockResponse.Builder().body(
            """{"error_code":"0","reply_list":[{"thread_id":"99","post_id":"12","is_floor":"0","time":"123","content":"回复","title":"帖子标题","fname":"测试","replyer":{"id":"7","name":"raw","name_show":"用户","portrait":"p"}}],"page":{"current_page":"1","has_more":"0"}}""",
        ).build())
        val service = DefaultTiebaAccountService(TiebaTransport(client), testRequestBuilder())

        val relationships = runBlocking { service.relationships(testAccount(), 42, UserRelationshipKind.Following, 2) }
        val messages = runBlocking { service.messages(testAccount(), MessageKind.Reply, 1) }

        assertEquals(7, relationships.users.single().id)
        assertEquals("https://himg.bdimg.com/sys/portrait/item/p", relationships.users.single().portrait)
        assertEquals(99, messages.messages.single().threadId)
        assertEquals(12u, messages.messages.single().postId)
        assertEquals("帖子标题", messages.messages.single().threadTitle)
        assertEquals("测试", messages.messages.single().forumName)
        assertFalse(messages.messages.single().isFloorReply)
    }

    @Test
    fun portraitNormalizationHandlesAbsoluteTokenAndControlCharacters() {
        assertEquals("https://example.com/a.jpg", TiebaRemoteUrl.portrait("https://example.com/a.jpg"))
        assertEquals("https://example.com/a.jpg", TiebaRemoteUrl.portrait("http://example.com/a.jpg"))
        assertEquals(
            "https://himg.bdimg.com/sys/portrait/item/portrait-token",
            TiebaRemoteUrl.portrait("portrait-token?timestamp=1"),
        )
        assertEquals(
            "https://himg.bdimg.com/sys/portrait/item/legacy-token",
            TiebaRemoteUrl.portrait("https://tb.himg.baidu.com/sys/portrait/item/legacy-token"),
        )
        assertEquals("", TiebaRemoteUrl.portrait("portrait\r\nX-Test: bad"))
        assertEquals("portrait-token", TiebaRemoteUrl.portraitToken(
            "https://tb.himg.baidu.com/sys/portrait/item/portrait-token",
        ))
        assertEquals("portrait-token", TiebaRemoteUrl.portraitToken(
            "https://himg.bdimg.com/sys/portrait/item/portrait-token",
        ))
    }

    private fun withServer(block: (MockWebServer, OkHttpClient) -> Unit) {
        MockWebServer().use { server ->
            server.start()
            val client = TiebaHttpClientFactory.create {
                addInterceptor { chain ->
                    val request = chain.request()
                    val local = server.url(request.url.encodedPath).newBuilder().apply {
                        request.url.query?.let(::encodedQuery)
                    }.build()
                    chain.proceed(request.newBuilder().url(local).build())
                }
            }
            block(server, client)
        }
    }
}

private fun RecordedRequest.formFields(): Map<String, String> = requireNotNull(body).utf8().split('&').associate { pair ->
    val separator = pair.indexOf('=')
    require(separator >= 0) { "Malformed form field" }
    URLDecoder.decode(pair.substring(0, separator), Charsets.UTF_8) to
        URLDecoder.decode(pair.substring(separator + 1), Charsets.UTF_8)
}
