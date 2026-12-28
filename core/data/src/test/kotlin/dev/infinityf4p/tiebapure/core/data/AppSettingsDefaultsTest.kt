package dev.infinityf4p.tiebapure.core.data

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AppSettingsDefaultsTest {
    @Test
    fun malformedValuesOnlyResetTheAffectedPreferences() = runBlocking {
        val malformed = preferencesOf(
            stringPreferencesKey("posting_enabled") to "true",
            intPreferencesKey("auto_sign_enabled") to 1,
            stringPreferencesKey("content_submission_risk_acknowledged_v2") to "yes",
            intPreferencesKey("reader_font_family") to 2,
            booleanPreferencesKey("reader_font_size") to true,
            booleanPreferencesKey("replying_enabled") to true,
            stringPreferencesKey("appearance") to "Dark",
        )
        val actual = flowOf(malformed).settingsValues().first()
        assertEquals(AppSettings(appearance = AppAppearance.Dark, replyingEnabled = true), actual)
    }

    @Test
    fun unreadableSettingsDefaultToDisabledAndRecoverWithoutRestart() = runBlocking {
        var attempts = 0
        val values = flow<Preferences> {
            if (++attempts == 1) throw IOException("unavailable")
            emit(preferencesOf(booleanPreferencesKey("liking_enabled") to true))
        }.settingsValues().take(2).toList()
        assertEquals(AppSettings(), values.first())
        assertTrue(values.last().likingEnabled)
    }

    @Test(expected = IllegalStateException::class)
    fun programmingErrorsAreNotTreatedAsUnreadableFiles() {
        runBlocking { flow<Preferences> { error("bad flow") }.settingsValues().first() }
    }

    @Test
    fun writeActionsRequireExplicitOptIn() {
        val settings = AppSettings()

        assertFalse(settings.postingEnabled)
        assertFalse(settings.replyingEnabled)
        assertFalse(settings.likingEnabled)
    }
}
