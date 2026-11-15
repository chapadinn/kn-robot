package dev.kn.robot.commands

import dev.kn.robot.RobotContext
import dev.kn.robot.activity.MinecraftStatus
import dev.kn.robot.tickets.TicketStorage
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.build.Commands
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.RejectedExecutionException

class RobotStatus(private val context: RobotContext, private val tickets: TicketStorage) : ListenerAdapter(), AutoCloseable {
    private val started = Instant.now()
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, ArrayBlockingQueue(8))
    fun register(client: net.dv8tion.jda.api.JDA) {
        client.getGuildById(context.settings.guild)!!.upsertCommand(
            Commands.slash("robot", "Estado do bot, servidor e atendimentos")
                .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
        ).queue({}, { context.logger.warning("Não foi possível registrar /robot.") })
    }
    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        if (event.name != "robot") return
        if (event.guild?.id != context.settings.guild || event.member?.hasPermission(Permission.MANAGE_SERVER) != true) {
            event.reply("Você precisa de Gerenciar servidor no Discord da rede.").setEphemeral(true).queue()
            return
        }
        event.deferReply(true).queue({ hook ->
            try { worker.execute {
                val players = runCatching { MinecraftStatus().query(context.settings.minecraftHost, context.settings.minecraftPort) }.getOrNull()
                val counts = runCatching { tickets.counts().joinToString("\n") }.getOrDefault("Banco indisponível")
                val embed = EmbedBuilder().setTitle("KN-Robot · Estado da rede").setColor(0xFF8A00)
                    .addField("Servidor", players?.let { "${it.online}/${it.max} jogadores online" } ?: "Indisponível", false)
                    .addField("Discord", "Latência: ${event.jda.gatewayPing} ms", true)
                    .addField("Ativo há", "${Duration.between(started, Instant.now()).toMinutes()} minutos", true)
                    .addField("Tickets", counts.ifBlank { "Nenhum atendimento" }.take(1024), false)
                    .setTimestamp(Instant.now()).build()
                hook.sendMessageEmbeds(embed).queue({}, {})
            } } catch (_: RejectedExecutionException) { hook.sendMessage("Aguarde um instante e tente novamente.").queue({}, {}) }
        }, {})
    }
    override fun close() { worker.shutdownNow() }
}
