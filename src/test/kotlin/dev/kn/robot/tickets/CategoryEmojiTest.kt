package dev.kn.robot.tickets

import kotlin.test.*

class CategoryEmojiTest {
    @Test fun `accepts unicode and custom emoji and supports removal`() {
        listOf("🛒", "👩‍💻", "🇧🇷", "1️⃣", "<:suporte:123456789012345678>", "<a:suporte:123456789012345678>").forEach {
            assertNotNull(CategoryEmoji.parse(CategoryEmoji.normalize(it)))
        }
        assertEquals("", CategoryEmoji.normalize(" remover "))
        assertNull(CategoryEmoji.parse(""))
    }
    @Test fun `rejects text and malformed custom emoji`() {
        listOf("compras", "ajuda 🛒", "<:suporte:123>").forEach {
            assertFailsWith<IllegalArgumentException> { CategoryEmoji.normalize(it) }
        }
    }
}
