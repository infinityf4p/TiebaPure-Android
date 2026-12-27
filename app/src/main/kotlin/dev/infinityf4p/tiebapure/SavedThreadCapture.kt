package dev.infinityf4p.tiebapure

import dev.infinityf4p.tiebapure.core.data.ThreadRepository
import dev.infinityf4p.tiebapure.core.model.Account
import dev.infinityf4p.tiebapure.core.model.Post
import dev.infinityf4p.tiebapure.core.model.ReplyPage
import dev.infinityf4p.tiebapure.core.model.Subpost
import dev.infinityf4p.tiebapure.core.model.ThreadReplySort

/** One read-only snapshot pass, isolated from database, media and backup writes. */
internal class SavedThreadCapture(
    private val repository: ThreadRepository,
    private val activeAccount: Account?,
) {
    suspend fun capture(baseline: SavedThreadSnapshot): SavedThreadSnapshot {
        val threadId = baseline.thread.id
        val first = attemptSavedThreadRequest {
            repository.page(
                threadId = threadId,
                page = 1,
                sort = ThreadReplySort.Ascending,
                account = activeAccount,
            )
        } ?: return baseline
        if (first.thread.id != threadId) return baseline
        val mainPost = first.mainPostResolved() ?: checkNotNull(baseline.mainPost).post
        val forum = first.forum.takeIf { it.id > 0 || it.name.isNotBlank() || it.displayName.isNotBlank() }
            ?: baseline.forum

        val postsById = linkedMapOf(mainPost.id to mainPost)
        val knownById = baseline.posts.associateBy { it.post.id }
        for ((id, known) in knownById) {
            val post = known.post
            if (post.floor > 1 && id > 0uL && post.threadId == threadId && id != mainPost.id) {
                postsById[id] = post
            }
        }
        var repliesComplete = capturePages(first, fetch = { number ->
            repository.page(
                threadId = threadId,
                page = number,
                forumId = forum.id.takeIf { it > 0 },
                sort = ThreadReplySort.Ascending,
                account = activeAccount,
            ).takeIf { it.thread.id == threadId }
        }) { page, seen ->
            for (post in page.posts) {
                if (post.floor <= 1 || post.id == 0uL || post.threadId != threadId || post.id == mainPost.id) continue
                postsById[post.id] = post
                seen?.add(post.id)
            }
        }

        val orderedPosts = postsById.values.sortedWith(compareBy<Post> { it.floor }.thenBy { it.id })
        if (orderedPosts.count { it.floor > 1 } < first.thread.replyCount.coerceAtLeast(0)) {
            repliesComplete = false
        }
        var subpostsComplete = true
        val savedPosts = orderedPosts.map { post ->
            val known = knownById[post.id]?.takeIf { it.post.floor == post.floor }?.subposts.orEmpty()
            val captured = loadAllSubposts(forum.id, post, known)
            if (!captured.complete) subpostsComplete = false
            SavedThreadPostSnapshot(post.copy(previewSubposts = emptyList()), captured.values)
        }
        return baseline.copy(
            thread = first.thread,
            forum = forum,
            posts = savedPosts,
            replyCaptureComplete = repliesComplete,
            subpostCaptureComplete = subpostsComplete,
        )
    }

    private suspend fun loadAllSubposts(
        forumId: Long,
        post: Post,
        knownSubposts: List<Subpost>,
    ): CapturedSubposts {
        val values = linkedMapOf<ULong, Subpost>()
        (knownSubposts + post.previewSubposts).forEach { subpost ->
            if (subpost.id > 0uL && subpost.floor > 0 && subpost.id !in values) {
                values[subpost.id] = subpost
            }
        }
        // Zero is also the protocol default for an omitted count. Previews
        // prove at least one child exists, but may represent only the first few.
        val hasPreview = knownSubposts.isNotEmpty() || post.previewSubposts.isNotEmpty()
        if (post.subpostCount <= 0 && !hasPreview) return CapturedSubposts(emptyList(), complete = true)
        if (post.subpostCount in 1..values.size) return CapturedSubposts(values.sortedSubposts(), complete = true)
        if (post.id == 0uL || forumId <= 0) return CapturedSubposts(values.sortedSubposts(), complete = false)
        suspend fun fetch(number: Int) = repository.subposts(
            threadId = post.threadId,
            postId = post.id,
            forumId = forumId,
            page = number,
            account = activeAccount,
        ).takeIf { it.parentPost.id == post.id && it.parentPost.threadId == post.threadId }

        val first = attemptSavedThreadRequest { fetch(1) }
            ?: return CapturedSubposts(values.sortedSubposts(), complete = false)
        val complete = capturePages(first, ::fetch) { page, seen ->
            for (subpost in page.subposts) {
                if (subpost.id == 0uL || subpost.floor <= 0) continue
                values[subpost.id] = subpost
                seen?.add(subpost.id)
            }
        }
        return CapturedSubposts(
            values.sortedSubposts(),
            complete && values.size >= maxOf(post.subpostCount, post.previewSubposts.size),
        )
    }

    /**
     * A known page range can survive an isolated failure. Without a count,
     * follow hasMore only while new IDs arrive, and flag the copy as partial.
     * Count network IDs separately from rows already present in the baseline.
     */
    private suspend fun <T : ReplyPage> capturePages(
        first: T,
        fetch: suspend (Int) -> T?,
        append: (T, MutableSet<ULong>?) -> Unit,
    ): Boolean {
        val knownCount = first.totalPage > 0
        var complete = first.totalPage in 1..MAXIMUM_PAGES
        val last = if (knownCount) minOf(first.totalPage, MAXIMUM_PAGES) else MAXIMUM_PAGES
        val seen = if (knownCount) null else mutableSetOf<ULong>()
        for (number in 1..last) {
            val page = if (number == 1) first else attemptSavedThreadRequest { fetch(number) }
            if (page == null || page.currentPage != number) {
                if (!knownCount) return false
                complete = false
                continue
            }
            val before = seen?.size
            append(page, seen)
            if (page.pageNumberInferred || page.totalPage > last) complete = false
            if (seen != null && (!page.hasMore || (number > 1 && seen.size == before))) break
            if (number == last && page.hasMore) complete = false
        }
        return complete
    }

    private companion object {
        const val MAXIMUM_PAGES = 10_000
    }

    private data class CapturedSubposts(val values: List<Subpost>, val complete: Boolean)
}

private fun LinkedHashMap<ULong, Subpost>.sortedSubposts(): List<Subpost> =
    values.sortedWith(compareBy<Subpost> { it.floor }.thenBy { it.id })
