package dev.infinityf4p.tiebapure

import android.net.Uri
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionKind
import dev.infinityf4p.tiebapure.core.model.ContentSubmissionTarget
import dev.infinityf4p.tiebapure.core.model.Forum
import dev.infinityf4p.tiebapure.core.model.UserRelationshipKind
import dev.infinityf4p.tiebapure.core.model.UserSummary
import dev.infinityf4p.tiebapure.feature.thread.ThreadInitialDestination

internal object Routes {
    const val DetailEmpty = "detail-empty"
    const val Search = "search"
    const val SearchPattern = "$Search?query={query}"
    const val ForumSearch = "search/forum/{forumName}"
    const val Forum = "forum/{forumName}"
    const val Thread = "thread/{threadId}?postId={postId}&initialDestination={initialDestination}"
    const val Login = "login"
    const val Settings = "settings"
    const val Reading = "settings/reading"
    const val Blocklist = "settings/blocklist"
    const val About = "about"
    const val History = "history"
    const val SavedThreads = "saved-threads"
    const val SavedThread = "saved-thread/{threadId}"
    const val Favorites = "favorites"
    const val Messages = "messages"
    const val FollowingUpdates = "following-updates"
    const val User = "user/{userId}/{userName}"
    const val Relationships = "relationships/{userId}/{userName}/{kind}"
    const val EditProfile = "edit-profile"
    const val Composer =
        "compose/{kind}/{forumId}/{forumName}/{threadId}/{parentPostId}/{parentFloor}/{subpostId}/{replyUserId}/{replyUserName}"
}

// Leave the optional query untyped so Navigation preserves the literal
// search term "null", which a nullable NavType.StringType treats as missing.
// Navigation has already decoded both path segments and query arguments.
// Decoding again would turn a literal "%2F" into "/" and corrupt trailing "%".
internal fun searchKeywordFrom(entry: NavBackStackEntry): String =
    entry.arguments?.getString("query").orEmpty()

internal fun NavHostController.openForum(forum: Forum) {
    val route = buildForumRoute(forum, Uri::encode) ?: return
    navigate(route)
}

internal fun threadRoute(
    threadId: Long,
    postId: ULong? = null,
    initialDestination: ThreadInitialDestination? = null,
): String = buildThreadRoute(threadId, postId, initialDestination)

internal fun userRoute(user: UserSummary): String =
    buildUserRoute(user, Uri::encode)

internal fun relationshipRoute(user: UserSummary, kind: UserRelationshipKind): String =
    "relationships/${user.id}/${Uri.encode(user.navigationName)}/${kind.name}"

internal fun userFrom(entry: NavBackStackEntry): UserSummary? {
    val id = entry.arguments?.getString("userId")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val displayName = entry.arguments?.getString("userName").orEmpty().ifBlank { "用户$id" }
    return UserSummary(id, displayName, displayName, "")
}

internal fun composerRoute(target: ContentSubmissionTarget): String = listOf(
    "compose",
    target.kind.name,
    target.forumId.toString(),
    Uri.encode(target.forumName),
    (target.threadId ?: 0).toString(),
    (target.parentPostId ?: 0u).toString(),
    (target.parentFloor ?: 0).toString(),
    (target.subpostId ?: 0u).toString(),
    (target.replyUser?.id ?: 0).toString(),
    Uri.encode(target.replyUser?.resolvedDisplayName.orEmpty().ifBlank { "-" }),
).joinToString("/")

internal fun composerTargetFrom(entry: NavBackStackEntry): ContentSubmissionTarget? {
    val arguments = entry.arguments ?: return null
    val kind = arguments.getString("kind")?.let { raw ->
        ContentSubmissionKind.entries.firstOrNull { it.name == raw }
    } ?: return null
    val forumId = arguments.getString("forumId")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val forumName = arguments.getString("forumName").orEmpty().takeIf(String::isNotBlank) ?: return null
    val replyUserId = arguments.getString("replyUserId")?.toLongOrNull()?.takeIf { it > 0 }
    val replyName = arguments.getString("replyUserName").orEmpty()
    return ContentSubmissionTarget(
        kind = kind,
        forumId = forumId,
        forumName = forumName,
        threadId = arguments.getString("threadId")?.toLongOrNull()?.takeIf { it > 0 },
        parentPostId = arguments.getString("parentPostId")?.toULongOrNull()?.takeIf { it > 0uL },
        parentFloor = arguments.getString("parentFloor")?.toIntOrNull()?.takeIf { it > 0 },
        subpostId = arguments.getString("subpostId")?.toULongOrNull()?.takeIf { it > 0uL },
        replyUser = replyUserId?.let { UserSummary(it, replyName, replyName, "") },
    )
}
