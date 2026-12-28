package dev.infinityf4p.tiebapure.feature.account

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginBoundaryTest {
    @Test fun loginMethodsUseBaiduAndShareTheSameTrustedTiebaCompletion() {
        assertEquals("wappass.baidu.com", URI(LoginMethod.Account.url).host)
        val qr = URI(LoginMethod.QrCode.url)
        assertEquals("passport.baidu.com", qr.host)
        assertEquals("/v2/", qr.path)
        assertEquals("login&tpl=tb&u=" + LoginBoundary.completionUrl, qr.query)
        for (method in LoginMethod.entries) {
            assertEquals(true, LoginBoundary.isAllowedUrl(method.url))
            assertEquals(false, LoginBoundary.isCompletionUrl(method.url))
            assertEquals(LoginBoundary.completionUrl, URI(method.url).query.substringAfter("&u="))
        }
    }

    @Test fun loginBoundaryAllowsOnlyBaiduHttps() {
        assertEquals(true, LoginBoundary.isAllowedUrl("https://wappass.baidu.com/passport"))
        assertEquals(false, LoginBoundary.isAllowedUrl("http://tieba.baidu.com/"))
        assertEquals(false, LoginBoundary.isAllowedUrl("https://baidu.com.evil.invalid/"))
        assertEquals(false, LoginBoundary.isAllowedUrl("https://user@tieba.baidu.com/"))
        assertEquals(false, LoginBoundary.isAllowedUrl("https://tieba.baidu.com:444/"))
        assertEquals(false, LoginBoundary.isAllowedUrl("tbclient://open"))
        assertEquals(true, LoginBoundary.isExternalAppRedirect("tbclient://open"))
        assertEquals(false, LoginBoundary.isExternalAppRedirect("https://tieba.baidu.com/"))
        assertEquals(true, LoginBoundary.isCompletionUrl(LoginBoundary.completionUrl))
        assertEquals(false, LoginBoundary.isCompletionUrl("https://user@tieba.baidu.com/index/tbwise/mine"))
    }

    @Test fun loginCookiesNeverExposeCredentialValuesInDiagnostics() {
        assertEquals("BaiduLoginCookies(redacted)", BaiduLoginCookies("abc", "def", "ghi").toString())
    }

    @Test fun loginCookieExtractionRequiresBothCredentials() {
        val result = LoginBoundary.extractCookies(listOf("BAIDUID=id; BDUSS=bd", "STOKEN=st"))
        assertEquals(BaiduLoginCookies("bd", "st", "id"), result)
        assertNull(LoginBoundary.extractCookies(listOf("BDUSS=bd")))
        assertNull(LoginBoundary.extractCookies(listOf("BDUSS=bad\r\nX=x; STOKEN=st")))
        assertEquals(true, LoginBoundary.hasPrimaryLoginCookie(listOf("BDUSS=bd")))
        assertEquals(true, LoginBoundary.hasPrimaryLoginCookie(listOf("BDUSS_BFESS=bd")))
        assertEquals(false, LoginBoundary.hasPrimaryLoginCookie(listOf("STOKEN=st")))
        assertEquals(false, LoginBoundary.hasPrimaryLoginCookie(listOf("BDUSS=bad\r\nX=x")))
    }
}
