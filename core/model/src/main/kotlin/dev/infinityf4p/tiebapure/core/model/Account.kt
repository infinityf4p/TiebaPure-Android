package dev.infinityf4p.tiebapure.core.model

import java.security.MessageDigest

/** Credentials collected by the isolated Baidu login WebView. */
data class BaiduWebCredentials(
    val bduss: String,
    val stoken: String,
    val baiduId: String? = null,
) {
    override fun toString() = "BaiduWebCredentials(redacted)"
}

data class Account(
    val uid: String,
    val name: String,
    val displayName: String,
    val portrait: String,
    val bduss: String,
    val stoken: String,
    val baiduId: String? = null,
    val tbs: String,
) {
    override fun toString() = "Account(redacted)"

    val id: String
        get() = uid

    val resolvedDisplayName: String
        get() = displayName.ifBlank { name }

    /** Only cookies required by the read-only web API. */
    fun minimalCookieHeader(): String = buildList {
        add("BDUSS=$bduss")
        add("STOKEN=$stoken")
        baiduId?.takeIf(String::isNotBlank)?.let { add("BAIDUID=$it") }
    }.joinToString("; ")

    fun sessionIdentity(): AccountSessionIdentity = AccountSessionIdentity(
        accountId = uid,
        bduss = bduss,
        stoken = stoken,
        baiduId = baiduId,
    )
}

/** Display metadata and a refreshed TBS do not define a new login session. */
@ConsistentCopyVisibility
data class AccountSessionIdentity internal constructor(
    val accountId: String,
    internal val bduss: String,
    internal val stoken: String,
    internal val baiduId: String?,
) {
    // Navigation and the write gate must distinguish the same sessions.
    // Only the fingerprint may be retained after invalidation.
    fun cacheKey(): String {
        val fields = listOf(accountId, bduss, stoken, baiduId)
        val material = fields.joinToString(separator = "") { value ->
            if (value == null) "-1:" else "${value.length}:$value"
        }
        return MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8)).toHexString()
    }

    override fun toString() = "AccountSessionIdentity(redacted)"
}
