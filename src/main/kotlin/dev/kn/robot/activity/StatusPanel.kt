package dev.kn.robot.activity

import dev.kn.robot.RobotSettings
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.exceptions.ErrorResponseException
import net.dv8tion.jda.api.requests.ErrorResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class StatusPanel(private val settings: RobotSettings, private val jda: JDA, private val config: Path) {
    private var messageId: String? = null

    fun update(online: Int?, max: Int?) {
        val channelId = settings.statusChannel.ifEmpty { return }
        val channel = jda.getGuildById(settings.guild)?.getTextChannelById(channelId)
            ?: error("Canal do painel de status não encontrado.")
        val state = config.resolveSibling("${config.fileName}.status-$channelId")
        if (messageId == null && Files.exists(state)) messageId = Files.readString(state).trim().ifEmpty { null }

        val maintenance = settings.maintenance
        val embed = EmbedBuilder().setTitle("Nout MC · Status da rede")
            .setColor(if (maintenance.isNotEmpty()) 0xffb52e else if (online != null) 0x36b878 else 0xe45f64)
            .addField("Status", if (maintenance.isNotEmpty()) "Em manutenção" else if (online != null) "Online" else "Sem resposta", true)
            .addField("Jogadores", if (online != null) "$online / $max" else "Indisponível", true)
            .addField("Endereço", "`${settings.minecraftHost}:${settings.minecraftPort}`", false)
            .setTimestamp(Instant.now())
        if (maintenance.isNotEmpty()) embed.setDescription(maintenance)
        val display = embed.build()
        messageId?.let { id ->
            try {
                channel.editMessageEmbedsById(id, display).complete()
                return
            } catch (error: ErrorResponseException) {
                if (error.errorResponse != ErrorResponse.UNKNOWN_MESSAGE) throw error
            }
        }
        val id = channel.sendMessageEmbeds(display).complete().id
        messageId = id
        Files.writeString(state, id)
    }
}
