package dev.kn.robot.tickets

import net.dv8tion.jda.api.entities.emoji.Emoji

object CategoryEmoji {
    fun normalize(input: String): String = input.trim().let { value ->
        if (value.equals("remover", true)) "" else value.also { parse(it) }
    }

    fun parse(value: String): Emoji? {
        if (value.isEmpty()) return null
        require(value.length <= 100 && (
            value.matches(Regex("<a?:[A-Za-z0-9_]{2,32}:[0-9]{16,22}>")) ||
                (!value.any { it.isWhitespace() } && value.codePoints().anyMatch { Character.getType(it) == Character.OTHER_SYMBOL.toInt() || it == 0x20E3 })
            ) && !value.contains(' ') && (value.startsWith('<') || !value.any { it in 'a'..'z' || it in 'A'..'Z' })) {
            "Use um emoji como 🛒, <:nome:ID>, <a:nome:ID> ou remover."
        }
        return Emoji.fromFormatted(value)
    }
}
