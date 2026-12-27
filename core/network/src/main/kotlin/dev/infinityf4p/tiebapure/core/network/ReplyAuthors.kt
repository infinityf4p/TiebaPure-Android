package dev.infinityf4p.tiebapure.core.network

import dev.infinityf4p.tiebapure.core.model.ContentBlock
import java.text.Normalizer
import tieba.UserOuterClass.User

/** A lookup shared by the parent post and all previews on a single response page. */
internal class ReplyAuthors(val byId: Map<Long, User>) {
    private val idsByName: Map<String, Long> by lazy(LazyThreadSafetyMode.NONE) {
        buildMap {
            for (user in byId.values) {
                if (user.id <= 0) continue
                for (name in listOf(user.nameShow, user.name)) {
                    val key = normalized(name)
                    if (key.isEmpty()) continue
                    val previous = get(key)
                    // Zero is never a valid user ID. Ambiguous aliases stay unresolved.
                    put(key, if (previous == null || previous == user.id) user.id else 0L)
                }
            }
        }
    }

    private fun uniqueId(name: String) = idsByName[normalized(name)]?.takeIf { it > 0 }

    fun resolve(blocks: List<ContentBlock>): List<ContentBlock> {
        val first = blocks.firstOrNull() as? ContentBlock.Text
        val hasPrefix = first?.value?.startsWith("回复") == true ||
            (first?.value == "回" && (blocks.getOrNull(1) as? ContentBlock.Text)?.value?.startsWith("复") == true)
        if (!hasPrefix && blocks.none { it is ContentBlock.Mention && it.userId == null }) return blocks

        return buildList {
            var index = 0
            if (hasPrefix) {
                // The preview API can split the leading quote across several text blocks.
                val text = buildString {
                    while (blocks.getOrNull(index) is ContentBlock.Text) {
                        append((blocks[index++] as ContentBlock.Text).value)
                    }
                }
                val delimiter = text.indexOfAny(charArrayOf('：', ':'), startIndex = 2)
                val shown = if (delimiter > 2) text.substring(2, delimiter).trim() else ""
                if (normalized(shown).isEmpty()) {
                    add(ContentBlock.Text(text))
                } else {
                    val start = text.indexOf(shown, startIndex = 2)
                    add(ContentBlock.Text(text.substring(0, start)))
                    add(ContentBlock.Mention(uniqueId(shown), shown))
                    add(ContentBlock.Text(text.substring(start + shown.length)))
                }
            }
            while (index < blocks.size) {
                val block = blocks[index++]
                add(
                    if (block is ContentBlock.Mention && block.userId == null) {
                        block.copy(userId = uniqueId(block.text))
                    } else block,
                )
            }
        }
    }

    private fun normalized(value: String): String =
        Normalizer.normalize(value.trim().trimStart('@').trim(), Normalizer.Form.NFKC).lowercase()
}
