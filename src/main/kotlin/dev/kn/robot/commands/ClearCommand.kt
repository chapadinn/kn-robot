package dev.kn.robot.commands

import dev.kn.robot.RobotContext
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.interactions.commands.build.OptionData
import java.time.OffsetDateTime

class ClearCommand(private val context: RobotContext) : ListenerAdapter() {
    fun register(client: JDA) {
        client.getGuildById(context.settings.guild)!!.upsertCommand(
            Commands.slash("clear", "Limpe mensagens recentes deste canal")
                .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MESSAGE_MANAGE))
                .addOptions(
                    OptionData(OptionType.INTEGER, "quantidade", "Quantas mensagens recentes verificar (1 a 100)", true)
                        .setRequiredRange(1L, 100L)
                )
        ).queue({}, { context.logger.warning("Não foi possível registrar /clear: ${it.message}") })
    }

    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        if (event.name != "clear") return
        val guild = event.guild ?: return
        if (guild.id != context.settings.guild) return
        val channel = event.channel.asGuildMessageChannel()
        if (event.member?.hasPermission(channel, Permission.MESSAGE_MANAGE) != true) {
            event.reply("Você precisa de Gerenciar mensagens neste canal.").setEphemeral(true).queue()
            return
        }
        if (!guild.selfMember.hasPermission(channel, Permission.MESSAGE_MANAGE, Permission.MESSAGE_HISTORY)) {
            event.reply("Preciso de Gerenciar mensagens e Ler histórico de mensagens neste canal.").setEphemeral(true).queue()
            return
        }
        val quantity = event.getOption("quantidade")?.asInt
        if (quantity == null || quantity !in 1..100) {
            event.reply("Informe uma quantidade entre 1 e 100.").setEphemeral(true).queue()
            return
        }
        event.deferReply(true).queue { hook ->
            val failure: (Throwable) -> Unit = {
                context.logger.warning("Falha no /clear no canal ${channel.id}: ${it.message}")
                hook.editOriginal("Não foi possível confirmar a limpeza. Confira o canal antes de tentar novamente.").queue()
            }
            try {
                channel.history.retrievePast(quantity).queue({ history ->
                    val cutoff = OffsetDateTime.now().minusDays(14).plusMinutes(1)
                    val messages = history.filter { !it.isPinned && it.type.canDelete() && it.timeCreated.isAfter(cutoff) }
                    val skipped = history.size - messages.size
                    if (messages.isEmpty()) {
                        hook.editOriginal("Nenhuma mensagem recente e não fixada para apagar.").queue()
                    } else {
                        try {
                            val deletion = if (messages.size == 1) messages.single().delete() else channel.deleteMessages(messages)
                            deletion.queue({
                                val result = if (messages.size == 1) "1 mensagem apagada." else "${messages.size} mensagens apagadas."
                                val detail = if (skipped > 0) " Mensagens preservadas: $skipped." else ""
                                hook.editOriginal(result + detail).queue()
                            }, failure)
                        } catch (error: RuntimeException) {
                            failure(error)
                        }
                    }
                }, failure)
            } catch (error: RuntimeException) {
                failure(error)
            }
        }
    }
}
