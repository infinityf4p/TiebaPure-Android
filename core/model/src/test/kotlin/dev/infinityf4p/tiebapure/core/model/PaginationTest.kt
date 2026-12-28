package dev.infinityf4p.tiebapure.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class PaginationTest {
    @Test
    fun mergeKeepsOrderWithinAndAcrossPagesWithExplicitConflictPolicy() {
        val rows = listOf(2 to "old", 1 to "one")
        val page = listOf(2 to "new", 3 to "three", 3 to "updated")
        val id: (Pair<Int, String>) -> Int = { it.first }
        assertEquals(rows + (3 to "three"), rows.mergePageBy(page, id))
        assertEquals(
            listOf(2 to "new", 1 to "one", 3 to "updated"),
            rows.mergePageBy(page, id, DuplicatePolicy.Update),
        )
        assertEquals(listOf(2 to "new"), rows.mergePageBy(page, id, DuplicatePolicy.Update, limit = 1))
        assertEquals(emptyList(), rows.mergePageBy(page, id, limit = 0))
    }
}
