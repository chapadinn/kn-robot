package dev.kn.robot

import java.nio.file.Path
import java.nio.file.Files
import java.util.Properties

data class RobotSettings(
    val token: String, val guild: String, val jdbc: String, val user: String, val password: String,
    val minecraftHost: String, val minecraftPort: Int, val interval: Long, val activity: String,
    val statusChannel: String = "", val maintenance: String = ""
) {
    companion object {
        fun read(path: Path): RobotSettings {
            val p = Properties().apply { Files.newBufferedReader(path).use { load(it) } }
            fun text(key: String, default: String = "") = p.getProperty(key, default).trim()
            val token = System.getenv("KN_ROBOT_TOKEN")?.takeIf { it.isNotBlank() } ?: text("discord.token")
            require(token.isNotBlank()) { "Configure KN_ROBOT_TOKEN ou discord.token." }
            val guild = text("discord.guild-id")
            require(guild.matches(Regex("[0-9]{16,22}"))) { "Configure discord.guild-id." }
            val port = text("minecraft.port", "25516").toInt()
            require(port in 1..65535)
            val jdbc = text("database.url")
            require(jdbc.startsWith("jdbc:mysql:")) { "Configure database.url com uma URL MySQL." }
            val channel = text("status.channel-id")
            require(channel.isEmpty() || channel.matches(Regex("[0-9]{16,22}"))) { "Configure status.channel-id com o ID de um canal de texto." }
            return RobotSettings(token, guild, jdbc, text("database.username"), text("database.password"),
                text("minecraft.host", "jogar.mounthost.com.br"), port, text("activity.interval-seconds", "30").toLong().coerceIn(15, 3600),
                text("activity.text", "{online}/{max} jogadores online | Nout"), channel, text("status.maintenance").take(500))
        }
    }
}
