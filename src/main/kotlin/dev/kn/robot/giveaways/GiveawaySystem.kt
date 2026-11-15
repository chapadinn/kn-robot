package dev.kn.robot.giveaways

import dev.kn.robot.AttemptLimiter
import dev.kn.robot.RobotContext
import dev.kn.robot.tickets.TicketRules
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel
import net.dv8tion.jda.api.entities.channel.ChannelType
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.interactions.InteractionHook
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.interactions.commands.build.OptionData
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData
import net.dv8tion.jda.api.interactions.components.buttons.Button
import net.dv8tion.jda.api.utils.FileUpload
import net.dv8tion.jda.api.utils.messages.MessageEditBuilder
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

class GiveawaySystem(private val context: RobotContext) : ListenerAdapter(), AutoCloseable {
    private val storage = GiveawayStorage(context)
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val capacity = Semaphore(60)
    private val limiter = AttemptLimiter()
    private lateinit var jda: JDA

    fun start(client: JDA) {
        jda = client
        storage.initialize()
        val id = OptionData(OptionType.STRING, "id", "ID mostrado no rodapé do sorteio", true).setMaxLength(32)
        val command = Commands.slash("sorteio", "Gerencie os sorteios da Nout")
            .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
            .addSubcommands(
                SubcommandData("criar", "Publique um sorteio").addOptions(
                    OptionData(OptionType.CHANNEL, "canal", "Canal do sorteio", true).setChannelTypes(ChannelType.TEXT),
                    OptionData(OptionType.STRING, "titulo", "Título", true).setMaxLength(200),
                    OptionData(OptionType.STRING, "premios", "Separe os prêmios com |", true).setMaxLength(900),
                    OptionData(OptionType.INTEGER, "vencedores", "Quantidade de vencedores", true).setRequiredRange(1,4),
                    OptionData(OptionType.INTEGER, "minutos", "Duração em minutos", true).setRequiredRange(1,43200),
                    OptionData(OptionType.BOOLEAN, "vinculado", "Exigir vínculo Minecraft"),
                    OptionData(OptionType.STRING, "imagem", "URL HTTPS do banner").setMaxLength(512)),
                SubcommandData("encerrar", "Encerre e apure o sorteio agora").addOptions(id),
                SubcommandData("ressortear", "Sorteie novamente uma posição").addOptions(
                    OptionData(OptionType.STRING, "id", "ID do sorteio", true).setMaxLength(32),
                    OptionData(OptionType.INTEGER, "posicao", "Posição para sortear novamente", true).setRequiredRange(1,4))
            )
        client.getGuildById(context.settings.guild)!!.upsertCommand(command).queue({ registered ->
            val subcommands = registered.subcommands.joinToString(", ") { it.name }
            context.logger.info("/sorteio registrado no servidor ${context.settings.guild}: $subcommands.")
        }, { error ->
            context.logger.warning("Falha ao registrar /sorteio no servidor ${context.settings.guild}: ${error.message}")
        })
        worker.scheduleWithFixedDelay({
            if (client.status == JDA.Status.CONNECTED) runCatching {
                storage.pending().forEach { id ->
                    runCatching { publish(storage.resolve(id)) }.onFailure { logFailure(it) }
                }
            }.onFailure { logFailure(it) }
        }, 0, 15, TimeUnit.SECONDS)
    }

    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        if (event.name != "sorteio") return
        if (event.guild?.id != context.settings.guild || event.member?.hasPermission(Permission.MANAGE_SERVER) != true) {
            event.reply("Você precisa da permissão Gerenciar servidor.").setEphemeral(true).queue()
            return
        }
        event.deferReply(true).queue { hook ->
            submit(hook) {
                when (event.subcommandName) {
                    "criar" -> create(event)
                    "encerrar", "ressortear" -> {
                        val id = event.getOption("id")!!.asString.trim()
                        val result = storage.resolve(id, early = true, reroll = event.getOption("posicao")?.asInt?.minus(1))
                        publish(result)
                        "Resultado atualizado."
                    }
                    else -> "Comando inválido."
                }
            }
        }
    }

    override fun onButtonInteraction(event: ButtonInteractionEvent) {
        val pieces = event.componentId.split(':')
        if (pieces.firstOrNull() != "kng") return
        if (pieces.size != 3 || event.guild?.id != context.settings.guild || event.user.isBot) return
        if (!limiter.allow(event.user.id)) {
            event.reply("Aguarde um minuto antes de tentar novamente.").setEphemeral(true).queue()
            return
        }
        event.deferReply(true).queue { hook ->
            submit(hook) {
                val id = pieces[2]
                val reply = storage.updateEntry(id, event.user.id, pieces[1] == "join")
                runCatching { publish(storage.resolve(id)) }.onFailure(::logFailure)
                reply
            }
        }
    }

    private fun create(event: SlashCommandInteractionEvent): String {
        val channel = event.getOption("canal")!!.asChannel.asTextChannel()
        val slots = event.getOption("vencedores")!!.asInt
        val prizes = event.getOption("premios")!!.asString.split('|').map(String::trim)
        require(prizes.size in slots..16 && prizes.all { it.isNotEmpty() && it.length <= 150 && '\n' !in it && '\r' !in it }) {
            "Informe de $slots a 16 prêmios separados por |, com até 150 caracteres por prêmio."
        }
        val id = UUID.randomUUID().toString().replace("-", "")
        val title = event.getOption("titulo")!!.asString.trim()
        require(title.isNotEmpty()) { "Informe um título." }
        val image = event.getOption("imagem")?.asString?.let(TicketRules::url).orEmpty()
        val ends = Instant.now().epochSecond + event.getOption("minutos")!!.asLong * 60
        val g = Giveaway(id, channel.id, "", title, prizes, slots, ends, event.getOption("vinculado")?.asBoolean ?: false, image)
        val publication = channel.sendMessageEmbeds(embed(g)).setAllowedMentions(emptyList())
        val message = if (g.image.isEmpty()) {
            requireNotNull(javaClass.getResourceAsStream("/branding/nout-sorteios.png")).use { banner ->
                FileUpload.fromData(banner, "nout-sorteios.png").use { publication.addFiles(it).complete() }
            }
        } else publication.complete()
        val published = g.copy(message = message.id)
        storage.create(published)
        publish(published)
        return "Sorteio publicado em <#${channel.id}>. ID: `$id`."
    }

    private fun publish(g: Giveaway) {
        val channel: TextChannel = jda.getGuildById(context.settings.guild)?.getTextChannelById(g.channel)
            ?: error("Canal do sorteio indisponível.")
        val message = MessageEditBuilder().setEmbeds(embed(g)).setAllowedMentions(emptyList())
        if (g.result == null) message.setActionRow(
            Button.success("kng:join:${g.id}", "Participar (${storage.participantCount(g.id)})"),
            Button.secondary("kng:leave:${g.id}", "Sair")
        ) else message.setComponents(emptyList())
        channel.editMessageById(g.message, message.build()).complete()
        storage.published(g.id)
    }

    private fun embed(g: Giveaway) = EmbedBuilder()
        .setTitle("🎁 ${g.title}")
        .setColor(if (g.result == null) 0xFFB52E else 0xE53935)
        .setDescription(if (g.result == null) buildString {
            append("Encerra <t:${g.ends}:R>\n")
            if (g.slots == 1) append("Esse sorteio irá ter apenas **1 vencedor**.")
            else append("Esse sorteio irá ter **${g.slots} vencedores**.")
            if (g.linked) append("\nRequer conta Minecraft vinculada.")
        } else buildString {
            append("**Esse sorteio está encerrado. Acompanhe o(s) vencedor(es) abaixo:**\n\n")
            g.result.forEachIndexed { position, winner ->
                if (g.slots > 1) append("**${position + 1}º lugar** · ")
                val prizes = g.prizesFor(position).joinToString(" + ")
                if (winner == null) append("Sem vencedor · $prizes")
                else append("<@$winner> ganhou **$prizes**")
                appendLine()
            }
        })
        .apply {
            setImage(g.image.ifEmpty { "attachment://nout-sorteios.png" })
            if (g.result == null) repeat(g.slots) { position ->
                val name = if (g.slots == 1) "Prêmios" else "${position + 1}º lugar"
                addField(name, g.prizesFor(position).joinToString("\n") { "• $it" }, false)
            }
        }.setFooter("Nout MC · Sorteio ${g.id}").build()

    private fun submit(hook: InteractionHook, action: () -> String) {
        if (!capacity.tryAcquire()) {
            hook.editOriginal("Muitas solicitações. Tente novamente em instantes.").queue()
            return
        }
        worker.execute {
            try {
                val reply = try { action() }
                catch (error: IllegalArgumentException) { error.message ?: "Dados inválidos." }
                catch (error: IllegalStateException) { error.message ?: "Operação indisponível." }
                catch (error: Exception) {
                    logFailure(error)
                    "Não foi possível concluir agora. Se a operação foi salva, a mensagem será sincronizada automaticamente."
                }
                hook.editOriginal(reply).setAllowedMentions(emptyList()).queue()
            } finally { capacity.release() }
        }
    }

    private fun logFailure(error: Throwable) {
        context.logger.warning("Falha no sorteio: ${error.javaClass.simpleName}")
    }

    override fun close() { worker.shutdownNow() }
}
