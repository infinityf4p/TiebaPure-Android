package dev.infinityf4p.tiebapure.core.network

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class TransportFailureTest {
    private val request = Request.Builder().url("https://example.invalid/").build()

    @Test
    fun offlineReadsAndUndispatchedWritesDoNotExposeTheHost() = runBlocking<Unit> {
        val failure = UnknownHostException("Unable to resolve host: private.example")
        val transport = TiebaTransport(TiebaHttpClientFactory.create { addInterceptor { throw failure } })
        val read = assertFailsWith<IOException> { transport.bytes(request) }
        val write = assertFailsWith<IOException> { transport.writeText(request) }

        assertEquals("无法连接贴吧，请检查网络后重试。", read.message)
        assertEquals(read.message, write.message)
        assertIs<UnknownHostException>(read.cause)
    }

    @Test
    fun onlyTheReadTimeoutSuggestsRetryAfterDispatch() = runBlocking<Unit> {
        val transport = TiebaTransport(TiebaHttpClientFactory.create {
            addInterceptor { chain ->
                chain.request().tag(WriteDispatchTracker::class.java)?.markRequestStarted()
                throw SocketTimeoutException("read timed out")
            }
        })
        val read = assertFailsWith<IOException> { transport.text(request) }
        val write = assertFailsWith<TiebaWriteException.OutcomeUnknown> { transport.writeBytes(request) }

        assertEquals("连接超时，请稍后重试。", read.message)
        assertTrue(write.message.orEmpty().contains("先刷新"))
    }

    @Test
    fun rejectedRedirectDoesNotDisplayTheLocation() = runBlocking<Unit> {
        val transport = TiebaTransport(TiebaHttpClientFactory.create {
            addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(302).message("Found")
                    .header("Location", "https://example.invalid/callback?ticket=private-value")
                    .body("".toResponseBody()).build()
            }
        })
        val failure = assertFailsWith<TiebaNetworkException.UnsafeRedirect> { transport.text(request) }
        assertFalse(failure.toString().contains("private-value"))
    }

    @Test
    fun typedResponseLimitIsNotReportedAsAConnectionProblem() = runBlocking<Unit> {
        val transport = TiebaTransport(TiebaHttpClientFactory.create(maximumResponseBytes = 2) {
            addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("too long".toResponseBody()).build()
            }
        })
        val error = assertFailsWith<TiebaNetworkException.ResponseTooLarge> { transport.bytes(request) }
        assertEquals(2L, error.limitBytes)
    }

    @Test
    fun nonSuccessfulResponseKeepsTheStatusAndDoesNotDisplayBodyText() = runBlocking<Unit> {
        val transport = TiebaTransport(TiebaHttpClientFactory.create {
            addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(503).message("Error").body("private-value".toResponseBody()).build()
            }
        })
        val failure = assertFailsWith<TiebaNetworkException.HttpStatus> { transport.bytes(request) }
        assertEquals(503, failure.code)
        assertFalse(failure.toString().contains("private-value"))
    }
}
