package dev.infinityf4p.tiebapure

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.text.SpannableString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppStartupDeviceTest {
    private fun withPreferences(test: (SharedPreferences, Context) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "startup-test-" + UUID.randomUUID()
        val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences
        }
        try {
            test(preferences, isolated)
        } finally {
            preferences.edit().clear().commit()
            if (android.os.Build.VERSION.SDK_INT >= 24) context.deleteSharedPreferences(name)
        }
    }

    @Test fun invalidInstallationIdIsReplacedOnceAndValidIdsArePreserved() = withPreferences { prefs, _ ->
        prefs.edit().putInt("tieba_client_id_v1", 123).commit()
        val id = installationClientId(prefs)
        assertTrue(id.isNotBlank())
        assertEquals(id, installationClientId(prefs))
        prefs.edit().putString("tieba_client_id_v1", "existing-installation-id").commit()
        assertEquals("existing-installation-id", installationClientId(prefs))
    }

    @Test fun invalidAndOldSignMarkersCannotClaimCompletion() = withPreferences { prefs, context ->
        var time = 1_786_550_400_000L
        val store = AutomaticSignStore(context) { time }
        store.markCompletedToday("fixture")
        assertTrue(store.hasCompletedToday("fixture"))
        assertFalse(store.hasCompletedToday("another"))
        time += 86_400_000L
        assertFalse(store.hasCompletedToday("fixture"))
        prefs.edit().putBoolean(prefs.all.keys.single(), true).commit()
        assertFalse(store.hasCompletedToday("fixture"))
    }

    @Test fun shareAcceptsTextAndSpansButNotAnArbitraryParcelable() {
        val link = "https://tieba.baidu.com/p/9734562888"
        fun parse(extra: Intent) = extra.externalNavigationInput()?.let(::parseExternalNavigation)
        fun intent() = Intent(Intent.ACTION_SEND).setType("text/plain")
        val target = ExternalNavigationDestination.Thread(9734562888L)
        assertEquals(target, parse(intent().putExtra(Intent.EXTRA_TEXT, link)))
        assertEquals(target, parse(intent().putExtra(Intent.EXTRA_TEXT, SpannableString(link))))
        assertNull(parse(intent().putExtra(Intent.EXTRA_TEXT, Uri.parse(link))))
    }
}
