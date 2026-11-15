package dev.kn.robot.clans

import dev.kn.robot.RobotContext
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.channel.ChannelType
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.interactions.commands.build.OptionData
import net.dv8tion.jda.api.interactions.components.buttons.Button
import net.dv8tion.jda.api.interactions.components.text.TextInput
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle
import net.dv8tion.jda.api.interactions.modals.Modal
import java.util.concurrent.Executors

internal class ClanSystem(private val context: RobotContext) : ListenerAdapter(), AutoCloseable {
    private val storage = ClanStorage(context)
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "KN-Robot-Clans").apply { isDaemon = true } }

    fun register(client: JDA) {
        storage.initialize()
        client.getGuildById(context.settings.guild)!!.upsertCommand(
            Commands.slash("clas", "Publicar painel de confirmação de clãs")
                .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
                .addOptions(
                    OptionData(OptionType.CHANNEL, "analise", "Canal privado da equipe", true).setChannelTypes(ChannelType.TEXT),
                    OptionData(OptionType.CHANNEL, "anuncios", "Canal dos clãs confirmados", true).setChannelTypes(ChannelType.TEXT)
                )
        ).queue({}, { context.logger.warning("Falha ao registrar /clas: ${it.message}") })
    }

    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        if (event.name != "clas" || event.guild?.id != context.settings.guild) return
        if (event.member?.hasPermission(Permission.MANAGE_SERVER) != true) {
            event.reply("Você precisa de Gerenciar servidor.").setEphemeral(true).queue()
            return
        }
        val guild = event.guild ?: return
        val review = guild.getTextChannelById(event.getOption("analise")!!.asChannel.id) ?: return
        val announcement = guild.getTextChannelById(event.getOption("anuncios")!!.asChannel.id) ?: return
        if (review.id == announcement.id || review.id == event.channel.id ||
            guild.publicRole.hasPermission(review, Permission.VIEW_CHANNEL)) {
            event.reply("Use um canal privado de análise separado do painel e dos anúncios.").setEphemeral(true).queue()
            return
        }
        if (listOf(review, announcement).any {
                !guild.selfMember.hasPermission(it, Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_EMBED_LINKS)
            }) {
            event.reply("O bot precisa ver e enviar embeds nos canais selecionados.").setEphemeral(true).queue()
            return
        }
        val panel = EmbedBuilder().setColor(0xffa321).setTitle("Confirmação de clãs")
            .setDescription("Vai jogar com seu clã na Nout MC? Informe os dados do grupo e aguarde a análise da equipe.")
            .setFooter("Nout MC • Clãs").build()
        event.channel.sendMessageEmbeds(panel)
            .setActionRow(Button.primary("kncl:form:${review.id}:${announcement.id}", "Confirmar meu clã"))
            .queue({ event.reply("Painel publicado.").setEphemeral(true).queue() },
                { event.reply("Não consegui publicar neste canal. Confira as permissões do bot.").setEphemeral(true).queue() })
    }

    override fun onButtonInteraction(event: ButtonInteractionEvent) {
        if (!event.componentId.startsWith("kncl:") || event.guild?.id != context.settings.guild) return
        val parts = event.componentId.split(':')
        if (parts.size == 4 && parts[1] == "form") {
            event.replyModal(Modal.create(event.componentId, "Confirmar clã na Nout MC")
                .addActionRow(field("name", "Nome do clã", 80))
                .addActionRow(field("leader", "Nick do líder no Minecraft", 32))
                .addActionRow(field("members", "Quantidade de membros", 4))
                .addActionRow(field("invite", "Convite do Discord do clã", 160))
                .build()).queue()
            return
        }
        if (parts.size != 3 || parts[1] !in setOf("approve", "deny")) return
        if (event.member?.hasPermission(Permission.MANAGE_SERVER) != true) {
            event.reply("Apenas a equipe responsável pode analisar clãs.").setEphemeral(true).queue()
            return
        }
        val approved = parts[1] == "approve"
        event.deferReply(true).queue { hook ->
            worker.execute {
                try {
                    val form = storage.decide(parts[2], event.user.id, if (approved) "approved" else "denied")
                    if (form == null) {
                        hook.editOriginal("Esta solicitação já foi analisada.").queue()
                    } else {
                        val status = if (approved) "Clã confirmado" else "Confirmação recusada"
                        event.message.editMessageEmbeds(embed(form, status, approved, true))
                            .setComponents(emptyList()).queue({}, ::log)
                        val channel = event.guild?.getTextChannelById(form.announcement)
                        if (approved && channel != null) {
                            channel.sendMessageEmbeds(embed(form, "Novo clã confirmado", true, false)).queue(
                                { hook.editOriginal("Aprovação salva e anunciada.").queue() },
                                { log(it); hook.editOriginal("Aprovação salva. O anúncio falhou no canal configurado.").queue() })
                        } else hook.editOriginal(if (approved) "Aprovação salva. Canal de anúncios indisponível." else "Recusa salva.").queue()
                        event.jda.retrieveUserById(form.applicant).queue({ user ->
                            user.openPrivateChannel().queue({ dm -> dm.sendMessageEmbeds(embed(form, status, approved, false)).queue({}, ::log) }, ::log)
                        }, ::log)
                    }
                } catch (error: Exception) {
                    log(error)
                    hook.editOriginal("Não foi possível concluir a análise.").queue()
                }
            }
        }
    }

    override fun onModalInteraction(event: ModalInteractionEvent) {
        if (!event.modalId.startsWith("kncl:form:") || event.guild?.id != context.settings.guild) return
        val parts = event.modalId.split(':')
        if (parts.size != 4) return
        val guild = event.guild ?: return
        val review = guild.getTextChannelById(parts[2])
        val name = event.getValue("name")?.asString?.trim().orEmpty()
        val leader = event.getValue("leader")?.asString?.trim().orEmpty()
        val members = event.getValue("members")?.asString?.trim()?.toIntOrNull()
        val invite = event.getValue("invite")?.asString?.trim().orEmpty()
        if (review == null || guild.publicRole.hasPermission(review, Permission.VIEW_CHANNEL)) {
            event.reply("Canal privado de análise indisponível. Avise a equipe.").setEphemeral(true).queue()
            return
        }
        if (name.length !in 2..80 || !leader.matches(Regex("[A-Za-z0-9_]{3,16}")) ||
            members == null || members !in 1..9999 ||
            !invite.matches(Regex("https://(?:discord\\.gg/|discord\\.com/invite/)[A-Za-z0-9-]+"))) {
            event.reply("Confira o nome do clã, o nick do líder, a quantidade e o link https de convite do Discord.")
                .setEphemeral(true).queue()
            return
        }
        val form = ClanForm(event.user.id, name, leader, members, invite, parts[3])
        event.deferReply(true).queue { hook ->
            worker.execute {
                try {
                    val id = storage.create(form)
                    if (id == null) hook.editOriginal("Você já tem uma confirmação em análise.").queue()
                    else review.sendMessageEmbeds(embed(form, "Clã aguardando análise", null, true)).setActionRow(
                        Button.success("kncl:approve:$id", "Aprovar"),
                        Button.danger("kncl:deny:$id", "Recusar")
                    ).queue({ hook.editOriginal("Solicitação enviada à equipe.").queue() }, { error ->
                        worker.execute {
                            log(error)
                            runCatching { storage.discard(id) }.onFailure(::log)
                            hook.editOriginal("O canal de análise não recebeu a solicitação. Avise a equipe.").queue()
                        }
                    })
                } catch (error: Exception) {
                    log(error)
                    hook.editOriginal("Não foi possível salvar a confirmação.").queue()
                }
            }
        }
    }

    private fun field(id: String, label: String, max: Int) =
        TextInput.create(id, label, TextInputStyle.SHORT).setRequired(true).setMaxLength(max).build()

    private fun embed(form: ClanForm, title: String, approved: Boolean?, privateDetails: Boolean) =
        EmbedBuilder().setTitle(title).setColor(when (approved) { true -> 0x42ba80; false -> 0xd65057; null -> 0xffa321 })
            .addField("Clã", form.name, true)
            .addField("Líder", form.leader, true)
            .addField("Membros", form.members.toString(), true)
            .apply { if (privateDetails) { addField("Solicitante", "<@${form.applicant}>", false); addField("Convite", form.invite, false) } }
            .setFooter("Nout MC • Clãs").build()

    private fun log(error: Throwable) { context.logger.warning("Falha no sistema de clãs: ${error.javaClass.simpleName}") }
    override fun close() { worker.shutdownNow() }
}
