package dev.infinityf4p.tiebapure

import dev.infinityf4p.tiebapure.core.data.BlocklistEntity
import dev.infinityf4p.tiebapure.core.model.ContentBlock
import dev.infinityf4p.tiebapure.core.model.Post
import dev.infinityf4p.tiebapure.core.model.Subpost
import dev.infinityf4p.tiebapure.core.model.SubpostPage
import dev.infinityf4p.tiebapure.core.model.TiebaContentFilterPolicy
import dev.infinityf4p.tiebapure.core.model.UserSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class AppContentFilterTest {
    @Test
    fun storedRulesFilterOnlyConfiguredUsersAndKeywordsAndKeepTheParent() {
        val snapshot = listOf(
            BlocklistEntity("User", "user:id:7", "旧昵称", 7, 0),
            BlocklistEntity("Keyword", "keyword:name:bad", " bad ", null, 0),
            BlocklistEntity("Unknown", "unknown", "普通", 9, 0),
        ).toBlocklistSnapshot()
        val author = UserSummary(9, "", "普通", "")
        val parent = Post(10u, 11, 9, author, null, null, emptyList(), 3, 0, previewSubposts = emptyList())
        val child = Subpost(21u, 0, author, null, listOf(ContentBlock.Text("普通回复")), null, 0)
        val hidden = listOf(
            child.copy(id = 22u, author = author.copy(id = 7, displayName = "新昵称")),
            child.copy(id = 23u, blocks = listOf(ContentBlock.Text("B"), ContentBlock.Text("AD"))),
        )
        val children = hidden + child
        val page = SubpostPage(parent.copy(previewSubposts = children), children, 1, 1, false)
        val filtered = TiebaContentFilterPolicy.filter(page, snapshot)
        assertEquals(9, filtered.parentPost.floor)
        assertEquals(listOf(child), filtered.parentPost.previewSubposts)
        assertEquals(listOf(child), filtered.subposts)
    }
}
