package dev.infinityf4p.tiebapure.feature.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortraitUrlTest {
    @Test fun buildsTrustedPortraitUrl() {
        assertEquals("https://himg.bdimg.com/sys/portrait/item/abc", portraitUrl("abc"))
        assertEquals("https://himg.bdimg.com/sys/portrait/item/abc", portraitUrl("abc?timestamp=1"))
        assertEquals(
            "https://himg.bdimg.com/sys/portrait/item/legacy-token",
            portraitUrl("http://tb.himg.baidu.com/sys/portrait/item/legacy-token"),
        )
        assertEquals(
            "https://himg.bdimg.com/sys/portrait/item/current-token",
            portraitUrl("https://himg.bdimg.com/sys/portrait/item/current-token"),
        )
    }

    @Test fun rejectsEmptyAndHeaderInjection() {
        assertNull(portraitUrl(""))
        assertNull(portraitUrl("abc\r\nX: y"))
        assertNull(portraitUrl("https://evil.example/sys/portrait/item/abc"))
        assertNull(portraitUrl("https://user@himg.bdimg.com/sys/portrait/item/abc"))
        assertNull(portraitUrl("https://himg.bdimg.com/sys/portrait/item/abc?x=1"))
        assertNull(portraitUrl("https://tb.himg.baidu.com/a"))
        assertNull(portraitUrl("../abc"))
    }
}
