package dev.infinityf4p.tiebapure.core.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.infinityf4p.tiebapure.core.model.Account
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AccountCredentialVault internal constructor(
    private val preferences: SharedPreferences,
    private val keyAlias: String,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("encrypted_account", Context.MODE_PRIVATE),
        KEY_ALIAS,
    )

    @Synchronized
    fun load(): AccountCredentialState {
        return try {
            val encoded = preferences.getString(PAYLOAD_KEY, null) ?: return AccountCredentialState()
            if (encoded.length !in MIN_HEX_LENGTH..MAX_HEX_LENGTH || encoded.length % 2 != 0) {
                return AccountCredentialState()
            }
            val payload = encoded.hexToByteArray()
            val existingKey = keyStore().getKey(keyAlias, null) as? SecretKey ?: return AccountCredentialState()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, existingKey, GCMParameterSpec(TAG_BITS, payload, 0, IV_BYTES))
            AccountCredentialCodec.decode(cipher.processRecord(payload, IV_BYTES))
        } catch (_: Exception) {
            // Preserve unreadable data for a later retry, including malformed
            // preferences from a previous installation.
            AccountCredentialState()
        }
    }

    @Synchronized
    fun save(state: AccountCredentialState) {
        if (state.accounts.isEmpty()) {
            clear()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.processRecord(AccountCredentialCodec.encode(state))
        val payload = cipher.iv + encrypted
        val encoded = payload.toHexString()
        check(cipher.iv.size == IV_BYTES && encoded.length <= MAX_HEX_LENGTH)
        check(preferences.edit().putString(PAYLOAD_KEY, encoded).commit())
    }

    @Synchronized
    fun clear() {
        check(preferences.edit().remove(PAYLOAD_KEY).commit())
        val store = keyStore()
        if (store.containsAlias(keyAlias)) store.deleteEntry(keyAlias)
    }

    // Older Android Keystore providers can fail to round-trip a large two-account
    // record in one call. Stream one authenticated message, keeping its wire
    // format and withholding the entire result until doFinal succeeds.
    private fun Cipher.processRecord(input: ByteArray, start: Int = 0): ByteArray {
        val length = input.size - start
        if (length <= CHUNK_BYTES) return doFinal(input, start, length)

        val output = ByteArrayOutputStream(length + TAG_BITS / 8)
        var offset = start
        while (input.size - offset > CHUNK_BYTES) {
            update(input, offset, CHUNK_BYTES)?.let(output::write)
            offset += CHUNK_BYTES
        }
        output.write(doFinal(input, offset, input.size - offset))
        return output.toByteArray()
    }

    private fun key(): SecretKey {
        val keyStore = keyStore()
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    keyAlias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private companion object {
        const val KEY_ALIAS = "dev.infinityf4p.tiebapure.account.v1"
        const val PAYLOAD_KEY = "payload"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val CHUNK_BYTES = 16 * 1_024
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val MIN_HEX_LENGTH = (IV_BYTES + TAG_BITS / 8) * 2
        const val MAX_HEX_LENGTH = MIN_HEX_LENGTH + AccountCredentialCodec.MAX_PAYLOAD_BYTES * 2
    }
}

internal object AccountCredentialCodec {
    private const val LEGACY_FORMAT_VERSION = 1
    private const val FORMAT_VERSION = 2
    private const val ACCOUNT_FIELD_COUNT = 8
    private const val MAX_FIELD_LENGTH = 4_096
    // writeUTF stores a two-byte size and up to three bytes per UTF-16
    // code unit. Count the active id as well as the version and account count.
    private const val MAX_UTF_BYTES = 2 + MAX_FIELD_LENGTH * 3
    const val MAX_PAYLOAD_BYTES = 8 + MAX_UTF_BYTES * (1 + ACCOUNT_FIELD_COUNT * AccountCredentialState.MAX_ACCOUNT_COUNT)

    fun encode(state: AccountCredentialState): ByteArray = ByteArrayOutputStream().use { bytes ->
        require(state.accounts.isNotEmpty())
        DataOutputStream(bytes).use { output ->
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(state.activeAccountId.orEmpty())
            output.writeInt(state.accounts.size)
            state.accounts.forEach { account -> writeAccount(output, account) }
        }
        bytes.toByteArray()
    }

    fun decode(payload: ByteArray): AccountCredentialState = DataInputStream(ByteArrayInputStream(payload)).use { input ->
        val state = when (input.readInt()) {
            LEGACY_FORMAT_VERSION -> readAccount(input).let { AccountCredentialState(listOf(it), it.id) }
            FORMAT_VERSION -> {
                val activeAccountId = input.readLimitedUtf()
                val accountCount = input.readInt().also {
                    require(it in 1..AccountCredentialState.MAX_ACCOUNT_COUNT)
                }
                AccountCredentialState(
                    accounts = List(accountCount) { readAccount(input) },
                    activeAccountId = activeAccountId,
                )
            }
            else -> error("不支持的账号凭据格式。")
        }
        require(input.available() == 0)
        state
    }

    private fun writeAccount(output: DataOutputStream, account: Account) {
        listOf(
            account.uid,
            account.name,
            account.displayName,
            account.portrait,
            account.bduss,
            account.stoken,
            account.baiduId.orEmpty(),
            account.tbs,
        ).forEach { value ->
            require(value.length <= MAX_FIELD_LENGTH)
            output.writeUTF(value)
        }
    }

    private fun readAccount(input: DataInputStream): Account {
        val values = List(ACCOUNT_FIELD_COUNT) { input.readLimitedUtf() }
        return Account(
            uid = values[0],
            name = values[1],
            displayName = values[2],
            portrait = values[3],
            bduss = values[4],
            stoken = values[5],
            baiduId = values[6].ifBlank { null },
            tbs = values[7],
        )
    }

    private fun DataInputStream.readLimitedUtf(): String = readUTF().also {
        require(it.length <= MAX_FIELD_LENGTH)
    }
}
