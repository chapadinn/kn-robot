package dev.kn.robot.welcome

import dev.kn.robot.RobotContext
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.entities.Role
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel
import net.dv8tion.jda.api.events.guild.member.GuildMemberJoinEvent
import net.dv8tion.jda.api.events.guild.member.update.GuildMemberUpdatePendingEvent
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.RejectedExecutionException

class WelcomeSystem(private val context: RobotContext) : ListenerAdapter(), AutoCloseable {
    private val storage = WelcomeStorage(context::openConnection)
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, ArrayBlockingQueue(64))
    @Volatile private var settings = WelcomeSettings()

    fun initialize() { storage.initialize(); settings = storage.read(context.settings.guild) }

    fun register(client: JDA) {
        val guild = client.getGuildById(context.settings.guild) ?: return
        listOf(WelcomeCommands.welcome(), WelcomeCommands.autorole()).forEach { command ->
            guild.upsertCommand(command).queue({}, { context.logger.warning("Falha ao registrar /${command.name}.") })
        }
    }

    private fun validateChannel(guild: Guild, id: String): TextChannel {
        val channel = guild.getTextChannelById(id) ?: error("Canal de boas-vindas não encontrado.")
        check(guild.selfMember.hasPermission(channel, Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND)) {
            "O bot precisa de Ver canal e Enviar mensagens no canal escolhido."
        }
        return channel
    }

    private fun validateRole(guild: Guild, id: String): Role {
        val role = guild.getRoleById(id) ?: error("Cargo automático não encontrado.")
        check(!role.isManaged && !role.isPublicRole) { "Escolha um cargo comum, sem usar @everyone ou cargos de integrações." }
        check(guild.selfMember.hasPermission(Permission.MANAGE_ROLES) && guild.selfMember.canInteract(role)) {
            "O bot precisa de Gerenciar cargos e seu cargo deve ficar acima do cargo automático."
        }
        return role
    }

    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        if (event.name !in setOf("welcome", "autorole")) return
        val guild = event.guild
        if (guild?.id != context.settings.guild || event.member?.hasPermission(Permission.MANAGE_SERVER) != true) {
            event.reply("Você precisa de Gerenciar servidor no Discord da rede.").setEphemeral(true).queue()
            return
        }
        event.deferReply(true).queue({ hook ->
            try { worker.execute {
                val result = try {
                    when (event.subcommandName) {
                        "configurar" -> {
                            val previous = settings
                            val updated = if (event.name == "welcome") {
                                val channel = event.getOption("canal")?.asChannel?.id ?: previous.channel
                                if (event.getOption("canal") != null) validateChannel(guild, channel)
                                previous.copy(channel = channel,
                                    message = event.getOption("mensagem")?.asString?.replace("\\n", "\n") ?: previous.message,
                                    enabled = event.getOption("ativo")?.asBoolean ?: previous.enabled)
                            } else {
                                val role = event.getOption("cargo")?.asRole?.id ?: previous.role
                                if (event.getOption("cargo") != null) validateRole(guild, role)
                                previous.copy(role = role, roleEnabled = event.getOption("ativo")?.asBoolean ?: previous.roleEnabled)
                            }
                            updated.validate()
                            if (event.name == "welcome" && updated.enabled) validateChannel(guild, updated.channel)
                            if (event.name == "autorole" && updated.roleEnabled) validateRole(guild, updated.role)
                            storage.save(guild.id, updated); settings = updated
                            "Configuração salva. " + status(event.name, updated)
                        }
                        "testar" -> settings.render(event.user.id, event.user.name, guild.name, guild.memberCount)
                        else -> status(event.name, settings)
                    }
                } catch (e: IllegalArgumentException) { e.message ?: "Configuração inválida." }
                catch (e: IllegalStateException) { e.message ?: "Operação indisponível." }
                catch (e: java.sql.SQLException) {
                    context.logger.warning("Falha ao salvar /${event.name}: SQLState=${e.sqlState}, código=${e.errorCode}.")
                    when (e.errorCode) {
                        1366 -> "O banco não aceitou um caractere da mensagem. Atualize o KN-Robot para corrigir o suporte a emojis (código 1366)."
                        1142, 1143 -> "O usuário MySQL não tem permissão para salvar essa configuração (código ${e.errorCode})."
                        1146 -> "A tabela de boas-vindas não existe. Reinicie o KN-Robot e confira o banco configurado (código 1146)."
                        else -> "Não foi possível salvar no banco (código ${e.errorCode}, estado ${e.sqlState}). Informe esses dados à equipe."
                    }
                }
                catch (e: Exception) {
                    context.logger.warning("Falha ao configurar /${event.name}: ${e.javaClass.simpleName}.")
                    "Não foi possível concluir (${e.javaClass.simpleName}). Informe esse erro à equipe."
                }
                hook.sendMessage(result).setAllowedMentions(emptyList()).queue({}, {})
            } } catch (_: RejectedExecutionException) { hook.sendMessage("Serviço ocupado. Tente novamente em instantes.").queue({}, {}) }
        }, {})
    }

    private fun status(command: String, config: WelcomeSettings): String = if (command == "welcome")
        "Boas-vindas: **${if (config.enabled) "ativadas" else "pausadas"}**. Canal: ${config.channel.ifBlank { "não configurado" }}. Use /welcome testar para uma prévia."
        else "Cargo automático: **${if (config.roleEnabled) "ativado" else "pausado"}**. Cargo: ${config.role.ifBlank { "não configurado" }}. Aplicado a novos membros humanos após a aprovação das regras."

    override fun onGuildMemberJoin(event: GuildMemberJoinEvent) {
        if (event.guild.id != context.settings.guild || event.user.isBot) return
        val config = settings
        if (config.enabled) {
            runCatching { validateChannel(event.guild, config.channel) }.onSuccess { channel ->
                channel.sendMessage(config.render(event.user.id, event.user.name, event.guild.name, event.guild.memberCount))
                    .setAllowedMentions(emptyList()).mentionUsers(event.user.id)
                    .queue({}, { logFailure("enviar boas-vindas", it) })
            }.onFailure { logFailure("enviar boas-vindas", it) }
        }
        if (!event.member.isPending) assignRole(event.member)
    }

    override fun onGuildMemberUpdatePending(event: GuildMemberUpdatePendingEvent) {
        if (event.guild.id == context.settings.guild && !event.newPending && !event.user.isBot) assignRole(event.member)
    }

    private fun assignRole(member: Member) {
        val config = settings
        if (!config.roleEnabled) return
        runCatching { validateRole(member.guild, config.role) }.onSuccess { role ->
            if (role !in member.roles) member.guild.addRoleToMember(member, role).reason("Cargo automático de entrada")
                .queue({}, { logFailure("atribuir cargo automático", it) })
        }.onFailure { logFailure("atribuir cargo automático", it) }
    }

    private fun logFailure(action: String, error: Throwable) {
        val code = (error as? net.dv8tion.jda.api.exceptions.ErrorResponseException)?.errorCode
        context.logger.warning("Não foi possível $action (${code ?: error.javaClass.simpleName}). Confira permissões, hierarquia de cargos e 2FA da conta dona do bot.")
    }

    override fun close() { worker.shutdownNow() }
}
