package dev.infinityf4p.tiebapure.core.model

data class Forum(
    val id: Long,
    val name: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val memberCount: Int = 0,
    val threadCount: Int = 0,
) {
    // Protocol names such as 网吧 are identifiers. Only a display-only
    // fallback may have a suffix that was added by the presentation layer.
    val routeName: String
        get() = name.trim().ifEmpty { displayName.trim().removeSuffix("吧").trim() }

    companion object {
        fun fromName(name: String): Forum = Forum(
            id = 0,
            name = name,
            displayName = if (name.endsWith("吧")) name else "${name}吧",
        )
    }
}

data class ForumInfo(
    val forumId: Long,
    val memberCount: Long,
    val postCount: Long,
    val threadCount: Long,
    val introduction: String,
    val primaryCategory: String? = null,
    val secondaryCategory: String? = null,
)

enum class ForumThreadCategory(
    val sortType: Int,
    val goodClassifyId: Int?,
) {
    ReplyTime(sortType = 0, goodClassifyId = null),
    PublishTime(sortType = 1, goodClassifyId = null),
    Featured(sortType = -1, goodClassifyId = 0),
}

data class ForumPage(
    val forum: Forum,
    val threads: List<ThreadSummary>,
    val currentPage: Int,
    val hasMore: Boolean,
)

data class ForumMembership(
    val forumId: Long,
    val isFollowed: Boolean,
)
