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
        if (post.subpostCount <= 0 && knownSubposts.isEmpty() && post.previewSubposts.isEmpty()) {
            return CapturedSubposts(emptyList(), complete = true)
        }
        val previews = (knownSubposts + post.previewSubposts).validSubposts()
        // A preview with an omitted count may represent just the first few.
        if (post.subpostCount in 1..previews.size) return CapturedSubposts(previews, complete = true)
        if (post.id == 0uL || forumId <= 0) return CapturedSubposts(previews, complete = false)

        suspend fun fetch(number: Int) = repository.subposts(
            threadId = post.threadId,
            postId = post.id,
            forumId = forumId,
            page = number,
            account = activeAccount,
        ).takeIf { it.parentPost.id == post.id && it.parentPost.threadId == post.threadId }

        val first = attemptSavedThreadRequest { fetch(1) }
            ?: return CapturedSubposts(previews, complete = false)
        // Keep the order of the full list. Previews can be ranked differently.
        val byId = linkedMapOf<ULong, Subpost>()
        val complete = capturePages(first, ::fetch) { page, seen ->
            for (subpost in page.subposts) {
                if (!subpost.isValidForSnapshot()) continue
                byId[subpost.id] = subpost
                seen?.add(subpost.id)
            }
        }
        for (preview in previews) {
            if (preview.id !in byId) byId[preview.id] = preview
        }
        return CapturedSubposts(
            byId.values.inSavedOrder(),
            complete && byId.size >= maxOf(post.subpostCount, post.previewSubposts.size),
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
