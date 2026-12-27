package dev.infinityf4p.tiebapure.core.model

/** Order is determined by the first occurrence, even when a later page updates a row. */
enum class DuplicatePolicy { KeepFirst, Update }

fun <T, K> List<T>.mergePageBy(
    incoming: List<T>,
    key: (T) -> K,
    duplicates: DuplicatePolicy = DuplicatePolicy.KeepFirst,
    limit: Int = Int.MAX_VALUE,
): List<T> {
    if (limit <= 0) return emptyList()
    val rows = LinkedHashMap<K, T>(minOf(size + incoming.size, limit))
    for (page in listOf(this, incoming)) {
        for (item in page) {
            val id = key(item)
            if (rows.size < limit || id in rows) {
                if (duplicates == DuplicatePolicy.Update || id !in rows) rows[id] = item
            }
            if (rows.size == limit && duplicates == DuplicatePolicy.KeepFirst) return rows.values.toList()
        }
    }
    return rows.values.toList()
}
