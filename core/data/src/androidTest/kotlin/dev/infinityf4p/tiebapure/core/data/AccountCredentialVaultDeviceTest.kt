package dev.infinityf4p.tiebapure.core.data

import android.content.Context
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.infinityf4p.tiebapure.core.model.Account
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccountCredentialVaultDeviceTest {
    private fun withVault(test: (AccountCredentialVault, SharedPreferences) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testId = "test-vault-${UUID.randomUUID()}"
        val preferences = context.getSharedPreferences(testId, Context.MODE_PRIVATE)
        val vault = AccountCredentialVault(preferences, testId)
        try {
            test(vault, preferences)
        } finally {
            vault.clear()
            check(preferences.edit().clear().commit())
            if (android.os.Build.VERSION.SDK_INT >= 24) context.deleteSharedPreferences(testId)
        }
    }

    private fun account(id: String, field: String) = Account(
        id, field, field, field, field, field, field, field,
    )

    @Test
    fun savedUnicodeAccountsRemainReadableAtTheCodecLimit() = withVault { vault, preferences ->
        val text = "中".repeat(4_096)
        val first = account("first", text)
        val second = account("second", text)
        val state = AccountCredentialState(listOf(first, second), first.id)
        vault.save(state)
        assertFalse(preferences.all.values.single().toString().contains(text))
        assertEquals(state, vault.load())
        vault.clear()
        assertTrue(preferences.all.isEmpty())
        assertEquals(AccountCredentialState(), vault.load())
    }

    @Test
    fun replacingLargeAccountsWithSmallOnesPreservesTheSelectedAccount() = withVault { vault, _ ->
        val primary = account("first", "sample")
        val base = AccountCredentialState().addOrReplace(primary)
        for (length in listOf(1_000, 2_400, 4_096)) {
            val other = account("second", "中".repeat(length))
            val both = AccountCredentialState(listOf(primary, other), other.id)
            vault.save(both)
            assertEquals(both, vault.load())
            vault.save(base)
            assertEquals(base, vault.load())
        }
    }

    @Test
    fun invalidReplacementLeavesThePreviouslySavedAccountReadable() = withVault { vault, _ ->
        val state = AccountCredentialState().addOrReplace(account("first", "sample"))
        vault.save(state)
        val invalid = state.addOrReplace(account("second", "x".repeat(4_097)))
        assertTrue(runCatching { vault.save(invalid) }.isFailure)
        assertEquals(state, vault.load())
    }

    @Test
    fun unreadablePreferenceDoesNotCrashStartupOrEraseOtherValues() = withVault { vault, preferences ->
        check(preferences.edit().putInt("payload", 7).putBoolean("other", true).commit())
        assertEquals(AccountCredentialState(), vault.load())
        assertTrue(preferences.getBoolean("other", false))
    }
}
