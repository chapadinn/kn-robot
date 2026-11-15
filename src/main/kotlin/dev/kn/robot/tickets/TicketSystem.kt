package dev.kn.robot.tickets

import dev.kn.robot.AttemptLimiter
import dev.kn.robot.RobotContext
import net.dv8tion.jda.api.EmbedBuilder
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.Guild
import net.dv8tion.jda.api.entities.Member
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent
import net.dv8tion.jda.api.hooks.ListenerAdapter
import net.dv8tion.jda.api.interactions.InteractionHook
import net.dv8tion.jda.api.interactions.components.ActionRow
import net.dv8tion.jda.api.interactions.components.buttons.Button
import net.dv8tion.jda.api.interactions.components.selections.SelectOption
import net.dv8tion.jda.api.interactions.components.selections.StringSelectMenu
import net.dv8tion.jda.api.interactions.components.text.TextInput
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle
import net.dv8tion.jda.api.interactions.modals.Modal
import net.dv8tion.jda.api.requests.RestAction
import net.dv8tion.jda.api.utils.FileUpload
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder
import net.dv8tion.jda.api.utils.messages.MessageEditData
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class TicketSystem(private val plugin: RobotContext) : ListenerAdapter() {
    val storage = TicketStorage(plugin::openConnection)
    private val io = ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,ArrayBlockingQueue(128), { r -> Thread(r,"KN-Tickets-IO").apply { isDaemon=true } })
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r,"KN-Tickets-Recovery").apply { isDaemon=true } }
    private val locks = Array(64) { ReentrantLock() }
    private val configLock = ReentrantLock()
    private val limiter = AttemptLimiter(20,60_000)
    private val adminLimiter = AttemptLimiter(60,60_000)
    @Volatile private var panels = emptyMap<String,TicketPanel>()
    @Volatile private var categories = emptyList<TicketCategory>()
    @Volatile private var client: JDA? = null
    fun initialize() { storage.initialize(); reload() }
    private fun reload() { panels=storage.panels().associateBy { it.id }; categories=storage.categories() }
    fun ready(jda: JDA) {
        client=jda
        val guild=jda.getGuildById(plugin.settings.guild) ?: return
        listOf(TicketCommands.config(),TicketCommands.ticket()).forEach { guild.upsertCommand(it).queue({}, { plugin.logger.warning("Falha ao registrar comandos de tickets. Confira applications.commands.") }) }
        if (started.compareAndSet(false,true)) timer.scheduleWithFixedDelay({
            if (jda.status == JDA.Status.CONNECTED) runCatching { recover(guild) }.onFailure { plugin.logger.warning("Tickets pendentes serão conferidos novamente em um minuto.") }
        },10,60,TimeUnit.SECONDS)
    }
    private val started = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun <T> RestAction<T>.await(): T = timeout(15,TimeUnit.SECONDS).complete()
    private fun run(hook: InteractionHook, task: ()->Unit) {
        try { io.execute {
            try { task() } catch (e: IllegalArgumentException) { reply(hook,e.message ?: "Dados inválidos.") }
            catch (e: IllegalStateException) { reply(hook,e.message ?: "Operação indisponível.") }
            catch (e: net.dv8tion.jda.api.exceptions.ErrorResponseException) {
                plugin.logger.warning("Discord recusou operação de tickets: código "+e.errorCode+" ("+e.errorResponse.name+").")
                val reason = when (e.errorCode) {
                    60003 -> "O Discord exige 2FA na conta dona do bot para criar canais neste servidor. Ative a autenticação de dois fatores nessa conta e tente novamente."
                    50013 -> "O bot não tem as permissões necessárias nesse canal ou categoria. Confira as permissões do cargo e do canal."
                    50001 -> "O bot não tem acesso ao canal ou recurso configurado. Confira os canais e cargos do painel."
                    10008 -> "A mensagem configurada foi apagada. Publique novamente o painel com /ticketconfig publicar."
                    50005 -> "Esse painel pertence a outro bot. Publique um novo painel com o KN-Robot."
                    10014 -> "O emoji personalizado não está disponível para o bot. Use um emoji desse Discord ou um emoji comum."
                    else -> "O Discord recusou a operação (código "+e.errorCode+"). Informe esse código à equipe."
                }
                reply(hook, reason)
            }
            catch (e: Exception) {
                plugin.logger.warning("Falha em tickets (${e.javaClass.simpleName}). Canais e históricos foram preservados; confira permissões, intents e conexão.")
                reply(hook,"Não foi possível concluir agora. Confira permissões e conexão. Operações já iniciadas serão recuperadas sem apagar o histórico.")
            }
        } } catch (_: RejectedExecutionException) { reply(hook,"O suporte está ocupado. Tente novamente em instantes.") }
    }
    private fun reply(hook: InteractionHook,text: String) { hook.sendMessage(text.take(1900)).setAllowedMentions(emptyList()).queue({}, {}) }
    private fun guild(): Guild = client?.getGuildById(plugin.settings.guild) ?: error("Discord indisponível.")
    private fun manager(member: Member) = member.hasPermission(Permission.MANAGE_SERVER)
    private fun staff(member: Member,t: Ticket) = TicketRules.isStaff(manager(member),member.roles.map { it.id }.toSet(),t.roles)
    private fun panel(id: String) = panels[TicketRules.key(id)] ?: error("Painel não encontrado. Use /ticketconfig painel.")
    private fun category(panel: String,key: String) = categories.firstOrNull { it.panel==panel && it.key==key } ?: error("Categoria indisponível.")
    private fun locked(id: Long, action: ()->Unit) { locks[(id % locks.size).toInt()].withLock(action) }
    private fun text(e: SlashCommandInteractionEvent,name: String) = e.getOption(name)?.asString
    override fun onSlashCommandInteraction(event: SlashCommandInteractionEvent) {
        if (event.name !in listOf("ticketconfig","ticket")) return
        if (event.guild?.id != plugin.settings.guild || event.member == null) { event.reply("Use este comando no Discord da rede.").setEphemeral(true).queue(); return }
        if (event.name == "ticketconfig" && !manager(event.member!!)) { event.reply("Você precisa de Gerenciar servidor para configurar tickets.").setEphemeral(true).queue(); return }
        if (!(if(event.name=="ticketconfig") adminLimiter else limiter).allow(event.user.id)) { event.reply("Aguarde um minuto antes de repetir comandos.").setEphemeral(true).queue(); return }
        event.deferReply(true).queue({ hook -> run(hook) {
            if (event.name=="ticketconfig") configLock.withLock { configure(event,hook) } else command(event,hook)
        } }, {})
    }
    private fun configure(e: SlashCommandInteractionEvent,hook: InteractionHook) {
        when (e.subcommandName) {
            "listar" -> {
                val list=panels.values.sortedBy { it.id }.joinToString("\n\n") { p -> "**${p.id}** · ${if(p.enabled) "ativo" else "pausado"} · limite ${p.limit} · intervalo ${p.cooldown}s\nCategorias: ${categories.filter { it.panel==p.id }.joinToString { it.key }}\nSite: ${p.site.ifBlank { "não configurado" }} · Logs: ${p.logs ?: "não configurado"}" }
                reply(hook,(list.ifBlank { "Nenhum painel. Comece com /ticketconfig painel painel:suporte." })+"\n\nTickets: "+storage.counts().joinToString())
            }
            "painel" -> { val id=TicketRules.key(text(e,"painel")!!); storage.savePanel(TicketPanel(id),true); reload(); reply(hook,"Painel **$id** criado. Defina logs e site com /ticketconfig configurar, adicione categorias e use /ticketconfig publicar.") }
            else -> {
                val p=panel(text(e,"painel")!!)
                when(e.subcommandName) {
                    "editar" -> {
                        val updated=p.copy(title=text(e,"titulo")?:p.title,description=text(e,"descricao")?.replace("\\n","\n")?:p.description,
                            color=text(e,"cor")?.let(TicketRules::color)?:p.color,button=text(e,"botao")?:p.button,footer=text(e,"rodape")?:p.footer,
                            image=text(e,"imagem")?.let(TicketRules::url)?:p.image,thumbnail=text(e,"miniatura")?.let(TicketRules::url)?:p.thumbnail,
                            shopUrl=text(e,"loja")?.let(TicketRules::url)?:p.shopUrl, shopLabel=text(e,"botao-loja")?:p.shopLabel,
                            openEmoji=text(e,"emoji-ticket")?.let(CategoryEmoji::normalize)?:p.openEmoji,
                            shopEmoji=text(e,"emoji-loja")?.let(CategoryEmoji::normalize)?:p.shopEmoji)
                        storage.savePanel(updated); reload(); refreshPanel(panel(p.id)); reply(hook,"Visual salvo. O painel publicado foi atualizado.")
                    }
                    "configurar" -> {
                        val logs=e.getOption("logs")?.asChannel?.asTextChannel()
                        if(logs!=null) validateLogs(logs)
                        val updated=p.copy(logs=logs?.id?:p.logs,site=text(e,"site")?.let(TicketRules::site)?:p.site,
                            limit=e.getOption("limite")?.asInt?:p.limit,cooldown=e.getOption("intervalo")?.asInt?:p.cooldown,
                            requireLinked=e.getOption("vinculado")?.asBoolean?:p.requireLinked,enabled=e.getOption("ativo")?.asBoolean?:p.enabled)
                        storage.savePanel(updated); reload(); refreshPanel(panel(p.id)); reply(hook,"Configuração salva. Novos tickets usarão as novas opções; os atendimentos existentes mantêm seus cargos e canal de registros.")
                    }
                    "categoria" -> {
                        val role=e.getOption("cargo")!!.asRole; require(role.id!=e.guild!!.id && !role.isManaged) { "Escolha um cargo de suporte, sem usar @everyone ou cargos de integrações." }
                        val parent=e.getOption("destino")!!.asChannel.asCategory()
                        check(e.guild!!.selfMember.hasPermission(parent,*botPermissions)) { "O bot precisa das permissões de tickets na categoria de destino." }
                        val key=TicketRules.key(text(e,"id")!!)
                        val existing=categories.firstOrNull { it.panel==p.id&&it.key==key }
                        storage.saveCategory(TicketCategory(p.id,key,text(e,"nome")!!,text(e,"descricao")?:"Fale com nossa equipe",parent.id,(existing?.roles?:emptySet())+role.id,
                            text(e,"emoji")?.let(CategoryEmoji::normalize) ?: existing?.emoji.orEmpty()))
                        reload(); reply(hook,"Categoria **$key** salva. Canais serão privados para o autor, cargos da equipe e bot. Administradores do Discord também têm acesso.")
                    }
                    "emoji" -> {
                        val cat = category(p.id, TicketRules.key(text(e,"categoria")!!))
                        storage.saveCategory(cat.copy(emoji = CategoryEmoji.normalize(text(e,"emoji")!!)))
                        reload(); reply(hook, "Emoji salvo. Abra novamente o seletor de categorias para ver a alteração.")
                    }
                    "equipe" -> {
                        val cat=category(p.id,TicketRules.key(text(e,"categoria")!!)); val role=e.getOption("cargo")!!.asRole
                        require(role.id!=e.guild!!.id&&!role.isManaged) { "Cargo de suporte inválido." }
                        storage.saveCategory(cat.copy(roles=if(text(e,"acao")=="adicionar") cat.roles+role.id else cat.roles-role.id)); reload()
                        reply(hook,"Equipe da categoria atualizada para novos tickets. Tickets existentes preservam a equipe original.")
                    }
                    "remover-categoria" -> { storage.removeCategory(p.id,TicketRules.key(text(e,"id")!!)); reload(); reply(hook,"Categoria removida do menu. Atendimentos existentes foram preservados.") }
                    "publicar" -> {
                        validate(p); val channel=e.getOption("canal")!!.asChannel.asTextChannel()
                        check(e.guild!!.selfMember.hasPermission(channel,Permission.VIEW_CHANNEL,Permission.MESSAGE_SEND,Permission.MESSAGE_EMBED_LINKS,Permission.MESSAGE_HISTORY)) { "O bot não pode enviar embeds e ler o histórico nesse canal." }
                        var updated=false
                        if (p.channel==channel.id&&p.message!=null) {
                            try { refreshPanel(p); updated=true }
                            catch (ex: net.dv8tion.jda.api.exceptions.ErrorResponseException) {
                                if (ex.errorResponse != net.dv8tion.jda.api.requests.ErrorResponse.UNKNOWN_MESSAGE) throw ex
                            }
                        }
                        if (!updated) {
                            if (p.channel!=null&&p.message!=null) runCatching { e.guild!!.getTextChannelById(p.channel)?.editMessageComponentsById(p.message,ActionRow.of(Button.secondary("knt:inactive","Painel substituído").asDisabled()))?.await() }
                            val message=channel.sendMessage(panelMessage(p)).await(); storage.publication(p.id,channel.id,message.id); reload()
                        }
                        reply(hook,"Painel publicado em <#${channel.id}>. Use o botão para testar a escolha de categoria e o formulário.")
                    }
                    "verificar" -> { validate(p); reply(hook,"Categorias, cargos, canal de registros e permissões conferidos. O site configurado é ${p.site}. Ative Message Content no portal do Discord para preservar o texto das conversas.") }
                }
            }
        }
    }
    private fun validateLogs(channel: TextChannel) {
        check(!channel.guild.publicRole.hasPermission(channel,Permission.VIEW_CHANNEL)) { "Escolha um canal de registros privado: @everyone não deve conseguir vê-lo." }
        check(channel.guild.selfMember.hasPermission(channel,Permission.VIEW_CHANNEL,Permission.MESSAGE_SEND,Permission.MESSAGE_EMBED_LINKS,Permission.MESSAGE_ATTACH_FILES,Permission.MESSAGE_HISTORY)) { "O bot precisa enviar mensagens, embeds, arquivos e ler o histórico no canal de registros." }
    }
    private fun validate(p: TicketPanel) {
        check(p.logs!=null&&p.site.isNotBlank()) { "Configure logs e site com /ticketconfig configurar." }
        validateLogs(guild().getTextChannelById(p.logs)?:error("Canal de registros não encontrado."))
        val cats=categories.filter { it.panel==p.id }; check(cats.isNotEmpty()) { "Adicione ao menos uma categoria de atendimento." }
        cats.forEach { c ->
            val parent=guild().getCategoryById(c.parent)?:error("Destino da categoria ${c.key} não encontrado.")
            check(guild().selfMember.hasPermission(parent,*botPermissions)) { "Faltam permissões do bot no destino ${c.name}." }
            check(c.roles.isNotEmpty()&&c.roles.all { guild().getRoleById(it)!=null&&it!=guild().id }) { "Cargo removido na categoria ${c.key}. Configure novamente." }
        }
    }
    private fun panelMessage(p: TicketPanel) = MessageCreateBuilder().setAllowedMentions(emptyList()).setEmbeds(
        EmbedBuilder().setTitle(p.title).setDescription(p.description).setColor(p.color).setFooter(p.footer.ifBlank { "Suporte Nout" })
            .apply { if(p.image.isNotBlank()) setImage(p.image); if(p.thumbnail.isNotBlank()) setThumbnail(p.thumbnail) }.build()
    ).setActionRow(buildList {
        val open = Button.secondary("knt:open:${p.id}",p.button).withDisabled(!p.enabled)
        add(CategoryEmoji.parse(p.openEmoji)?.let(open::withEmoji) ?: open)
        if (p.shopUrl.isNotEmpty()) {
            val shop = Button.link(p.shopUrl, p.shopLabel)
            add(CategoryEmoji.parse(p.shopEmoji)?.let(shop::withEmoji) ?: shop)
        }
    }).build()
    private fun refreshPanel(p: TicketPanel) {
        if(p.channel==null||p.message==null) return
        val channel=guild().getTextChannelById(p.channel)?:return
        channel.editMessageById(p.message,MessageEditData.fromCreateData(panelMessage(p))).await()
    }
    override fun onButtonInteraction(e: ButtonInteractionEvent) {
        if(!e.componentId.startsWith("knt:")) return
        if(e.guild?.id!=plugin.settings.guild||e.member==null) { e.reply("Use o Discord da rede.").setEphemeral(true).queue(); return }
        if(!limiter.allow(e.user.id)) { e.reply("Aguarde um minuto antes de repetir ações.").setEphemeral(true).queue(); return }
        if(e.componentId.startsWith("knt:open:")) {
            val p=panels[e.componentId.substringAfter("knt:open:")]
            if(p==null||!p.enabled||p.channel!=e.channel.id||p.message!=e.messageId) { e.reply("Este painel não está ativo. Procure o painel atual de suporte.").setEphemeral(true).queue(); return }
            val cats=categories.filter { it.panel==p.id }
            if(cats.isEmpty()) { e.reply("A equipe ainda está configurando as categorias.").setEphemeral(true).queue(); return }
            val menu=StringSelectMenu.create("knt:category:${p.id}").setPlaceholder("Escolha sua categoria de suporte")
            cats.forEach { category ->
                var option = SelectOption.of(category.name, category.key).withDescription(category.description)
                CategoryEmoji.parse(category.emoji)?.let { option = option.withEmoji(it) }
                menu.addOptions(option)
            }
            e.reply("Como podemos ajudar? Escolha uma categoria abaixo.").addActionRow(menu.build()).setEphemeral(true).queue(); return
        }
        // A modal must be shown within the interaction deadline; authorize again on submit.
        if(e.componentId=="knt:close") {
            e.replyModal(Modal.create("knt:close","Encerrar atendimento").addActionRow(TextInput.create("reason","Motivo do encerramento",TextInputStyle.PARAGRAPH).setRequired(true).setMaxLength(1000).build()).build()).queue(); return
        }
        e.deferReply(true).queue({ hook -> run(hook) {
            val ticket=storage.byChannel(e.channel.id)?:error("Este canal não é um ticket registrado.")
            locked(ticket.id) {
                val t=storage.byId(ticket.id)!!; val member=e.member!!
                when(e.componentId) {
                    "knt:claim" -> claim(t,member,hook)
                    "knt:history" -> history(t,member,hook)
                    "knt:reopen" -> reopen(t,member,hook)
                    "knt:delete" -> { check(staff(member,t)&&t.state=="closed") { "Apenas a equipe pode excluir um ticket fechado." }; hook.sendMessage("Excluir este canal? A conversa HTML e seu link serão preservados. Esta ação remove o canal do Discord.").addActionRow(Button.danger("knt:delete-confirm","Confirmar exclusão"),Button.secondary("knt:cancel","Cancelar")).queue() }
                    "knt:delete-confirm" -> delete(t,member,hook)
                    "knt:cancel" -> reply(hook,"Exclusão cancelada.")
                    else -> reply(hook,"Use os controles atuais do atendimento.")
                }
            }
        } }, {})
    }
    override fun onStringSelectInteraction(e: StringSelectInteractionEvent) {
        if(!e.componentId.startsWith("knt:category:")) return
        if(e.guild?.id!=plugin.settings.guild||e.member==null) return
        val p=panels[e.componentId.substringAfter("knt:category:")]
        val cat=categories.firstOrNull { it.panel==p?.id&&it.key==e.values.firstOrNull() }
        if(p==null||!p.enabled||cat==null) { e.reply("Categoria indisponível. Abra novamente o painel.").setEphemeral(true).queue(); return }
        val modal=Modal.create("knt:new:${p.id}:${cat.key}","Atendimento · ${cat.name}".take(45))
            .addActionRow(TextInput.create("subject","Assunto",TextInputStyle.SHORT).setRequired(true).setMinLength(3).setMaxLength(100).build())
            .addActionRow(TextInput.create("body","Como podemos ajudar?",TextInputStyle.PARAGRAPH).setRequired(true).setMinLength(10).setMaxLength(2000).build())
            .addActionRow(TextInput.create("nickname","Nickname no Minecraft (opcional)",TextInputStyle.SHORT).setRequired(false).setMaxLength(32).build()).build()
        e.replyModal(modal).queue()
    }
    override fun onModalInteraction(e: ModalInteractionEvent) {
        if(!e.modalId.startsWith("knt:")) return
        if(e.guild?.id!=plugin.settings.guild||e.member==null) return
        if(!limiter.allow(e.user.id)) { e.reply("Aguarde um minuto antes de repetir ações.").setEphemeral(true).queue(); return }
        e.deferReply(true).queue({ hook -> run(hook) {
            if(e.modalId=="knt:close") {
                val ticket=storage.byChannel(e.channel!!.id)?:error("Este canal não é um ticket.")
                locked(ticket.id) { close(storage.byId(ticket.id)!!,e.member!!,e.getValue("reason")!!.asString,hook) }
            } else {
                val parts=e.modalId.split(':'); require(parts.size==4&&parts[1]=="new") { "Formulário inválido." }
                create(e,hook,parts[2],parts[3])
            }
        } }, {})
    }
    private fun create(e: ModalInteractionEvent,hook: InteractionHook,panelId: String,key: String) {
        val p=panel(panelId); check(p.enabled) { "Painel pausado." }; val cat=category(p.id,key)
        // Validate permissions before reserving to avoid consuming a user's limit for a bad configuration.
        val parent=guild().getCategoryById(cat.parent)?:error("Destino não encontrado.")
        check(guild().selfMember.hasPermission(parent,*botPermissions)) { "A equipe precisa corrigir as permissões do bot." }
        validateLogs(p.logs?.let { guild().getTextChannelById(it) }?:error("A equipe precisa configurar um canal de registros."))
        check(cat.roles.all { guild().getRoleById(it)!=null }) { "A equipe precisa corrigir os cargos de suporte." }
        val t=storage.reserve(e.id,p.id,cat.key,e.user.id,e.getValue("subject")!!.asString.trim(),e.getValue("body")!!.asString.trim(),e.getValue("nickname")?.asString?.trim()?:"")
        locked(t.id) {
            if(t.channel!=null) { reply(hook,"Você já pode acessar <#${t.channel}>."); return@locked }
            check(t.state=="creating") { "Este atendimento já foi processado." }
            val action=parent.createTextChannel("ticket-${t.id}-${cat.key}".take(90)).clearPermissionOverrides()
                .setTopic("kn-ticket:${t.id}|owner:${t.owner}|${cat.name}".take(1000))
                .addRolePermissionOverride(guild().idLong,emptyList(),listOf(Permission.VIEW_CHANNEL)+threadPermissions)
                .addMemberPermissionOverride(guild().selfMember.idLong,botPermissions.toList(),emptyList())
                .addMemberPermissionOverride(t.owner.toLong(),participantPermissions,emptyList())
            t.roles.forEach { action.addRolePermissionOverride(it.toLong(),participantPermissions,emptyList()) }
            val channel = try {
                action.reason("Ticket #undefined aberto pelo usuário undefined").await()
            } catch (e: net.dv8tion.jda.api.exceptions.ErrorResponseException) {
                // A definite Discord rejection created no channel; uncertain network failures stay recoverable.
                if (e.errorCode in setOf(60003, 50013, 50001, 50035, 30013, 30030)) storage.failCreation(t.id)
                throw e
            }
            check(storage.bind(t.id,channel.id)) { "Canal criado; aguarde a recuperação do registro." }
            welcome(storage.byId(t.id)!!,channel)
            reply(hook,"Seu ticket **#${t.id}** está pronto: <#${channel.id}>. Somente você, a equipe e administradores podem vê-lo.")
        }
    }
    private fun welcome(t: Ticket,channel: TextChannel) {
        val embed=EmbedBuilder().setColor(0xFF8A00).setTitle("Atendimento #${t.id} · ${t.subject}".take(256))
            .setDescription("Obrigado por entrar em contato! Nossa equipe responderá por aqui.\n\n${t.body}")
            .addField("Autor","<@${t.owner}>",true).addField("Categoria",t.category,true)
            .addField("Minecraft",t.nickname.ifBlank { "Não informado" },true).setFooter("Nout · Evite compartilhar senhas e dados de pagamento.").setTimestamp(t.created).build()
        channel.sendMessage(MessageCreateBuilder().setAllowedMentions(emptyList()).setEmbeds(embed).setActionRow(
            Button.primary("knt:claim","Assumir atendimento"),Button.danger("knt:close","Fechar ticket"),Button.secondary("knt:history","Histórico HTML")
        ).build()).await()
    }
    private fun command(e: SlashCommandInteractionEvent,hook: InteractionHook) {
        if(e.subcommandName=="ajuda") { reply(hook,"**Atendimento Nout**\nAbra um ticket pelo painel de suporte.\n`/ticket info` · dados do atendimento\n`/ticket fechar` · encerrar e salvar histórico\n`/ticket historico` · HTML no site da Nout\n**Equipe:** assumir, liberar, adicionar, remover, reabrir, excluir.\n**Configuração:** `/ticketconfig painel`, configurar, categoria, editar, publicar, verificar e listar."); return }
        val ticket=storage.byChannel(e.channel.id)?:error("Use este comando dentro de um canal de ticket.")
        locked(ticket.id) {
            val t=storage.byId(ticket.id)!!; val member=e.member!!
            when(e.subcommandName) {
                "info" -> { check(TicketRules.canClose(member.id,t.owner,staff(member,t))||member.id in storage.members(t.id)) { "Você não participa deste atendimento." }; reply(hook,"**Ticket #${t.id}**\nAssunto: ${t.subject}\nAutor: <@${t.owner}>\nCategoria: ${t.category}\nEstado: ${t.state}\nResponsável: ${t.assignee?.let { "<@$it>" }?:"ainda não assumido"}\nAbertura: <t:${t.created.epochSecond}:f>") }
                "assumir" -> claim(t,member,hook)
                "liberar" -> { check(staff(member,t)) { "Apenas a equipe pode liberar atendimentos." }; check(storage.release(t.id,member.id,manager(member))) { "Somente o responsável ou um gerente pode liberar este ticket." }; notice(t,"Atendimento liberado por <@${member.id}>."); reply(hook,"Atendimento liberado.") }
                "fechar" -> close(t,member,text(e,"motivo")?:"Atendimento finalizado",hook)
                "reabrir" -> reopen(t,member,hook)
                "adicionar","remover" -> {
                    check(staff(member,t)&&t.state=="open") { "Apenas a equipe pode alterar participantes de um ticket aberto." }
                    val user=e.getOption("usuario")!!.asUser
                    require(!user.isBot&&user.id!=t.owner) { "Não é possível alterar o autor ou adicionar bots como participantes." }
                    val target=guild().retrieveMemberById(user.id).await()
                    require(!staff(target,t)) { "Essa pessoa já possui acesso pela equipe. Gerencie seus cargos no Discord." }
                    val add=e.subcommandName=="adicionar"; val channel=channel(t)
                    if(add) {
                        check(storage.members(t.id).size<10||user.id in storage.members(t.id)) { "Limite de 10 participantes adicionais." }
                        storage.member(t.id,user.id,true,member.id)
                        channel.upsertPermissionOverride(target).setAllowed(participantPermissions).setDenied(emptyList()).await()
                    } else {
                        check(user.id in storage.members(t.id)) { "Essa pessoa não é um participante adicional." }
                        channel.upsertPermissionOverride(target).setAllowed(emptyList()).setDenied(Permission.VIEW_CHANNEL).await()
                        storage.member(t.id,user.id,false,member.id)
                    }
                    notice(t,"Participante <@${user.id}> ${if(add) "adicionado" else "removido"} por <@${member.id}>."); reply(hook,"Participante ${if(add) "adicionado" else "removido"}.")
                }
                "historico" -> history(t,member,hook)
                "reparar" -> {
                    check(manager(member)) { "Apenas quem tem Gerenciar servidor pode reparar um ticket." }
                    e.getOption("logs")?.asChannel?.asTextChannel()?.let { logs -> validateLogs(logs); storage.rerouteLogs(t.id,logs.id,member.id) }
                    val current=storage.byId(t.id)!!
                    when(current.state) {
                        "closing" -> completeClose(current)
                        "reopening" -> completeReopen(current)
                        "open" -> welcome(current,channel(current))
                        "closed" -> archiveLog(current,storage.transcript(t.id)?:error("Histórico não encontrado."))
                        else -> error("Aguarde a recuperação automática desta operação.")
                    }
                    reply(hook,"Ticket conferido e controles/registros recuperados.")
                }
                "excluir" -> {
                    check(staff(member,t)&&t.state=="closed") { "Apenas a equipe pode excluir um ticket fechado." }
                    hook.sendMessage("Excluir o canal fechado? O histórico HTML continuará no site.").addActionRow(Button.danger("knt:delete-confirm","Confirmar exclusão"),Button.secondary("knt:cancel","Cancelar")).await()
                }
            }
        }
    }
    private fun claim(t: Ticket,member: Member,hook: InteractionHook) {
        check(staff(member,t)) { "Apenas a equipe pode assumir atendimentos." }
        check(storage.claim(t.id,member.id)) { "Este ticket está fechado ou já foi assumido por outra pessoa." }
        notice(t,"Atendimento assumido por <@${member.id}>."); reply(hook,"Você assumiu o ticket #${t.id}.")
    }
    private fun channel(t: Ticket) = t.channel?.let { guild().getTextChannelById(it) }?:error("Canal não encontrado. O registro foi preservado.")
    private fun notice(t: Ticket,text: String) { channel(t).sendMessage(text).setAllowedMentions(emptyList()).await() }
    private fun close(t: Ticket,member: Member,reason: String,hook: InteractionHook) {
        check(TicketRules.canClose(member.id,t.owner,staff(member,t))) { "Apenas o autor ou a equipe pode fechar este ticket." }
        check(t.state=="open"||t.state=="closing") { "O ticket não está aberto." }
        if(t.state=="open") check(storage.transition(t.id,"open","closing",member.id,reason.take(1000))) { "O ticket está sendo atualizado." }
        completeClose(storage.byId(t.id)!!)
        val url=transcriptUrl(storage.byId(t.id)!!)
        hook.sendMessage("Atendimento encerrado. O histórico foi preservado com a identidade da Nout.").addActionRow(Button.link(url,"Abrir histórico no site")).await()
    }
    private fun permissions(t: Ticket,open: Boolean) {
        val c=channel(t); val allow=if(open) participantPermissions else readPermissions
        val deny=if(open) threadPermissions else listOf(Permission.MESSAGE_SEND)+threadPermissions
        val manager=c.manager.putRolePermissionOverride(guild().idLong,emptyList(),listOf(Permission.VIEW_CHANNEL)+deny)
        // Member overrides take precedence over roles, so apply the author's override explicitly.
        (storage.members(t.id)+t.owner).forEach { id ->
            manager.putMemberPermissionOverride(id.toLong(),allow,deny)
        }
        t.roles.forEach { id -> guild().getRoleById(id)?.let { manager.putRolePermissionOverride(it.idLong,allow,deny) } }
        manager.await()
    }
    private fun completeClose(t: Ticket) {
        permissions(t,false)
        val bytes=export(t)
        storage.saveTranscript(t.id,bytes)
        archiveLog(t,bytes)
        storage.finish(t.id,"closing","closed")
        channel(t).sendMessage(MessageCreateBuilder().setAllowedMentions(emptyList()).setEmbeds(
            EmbedBuilder().setTitle("Atendimento encerrado").setDescription("O histórico está preservado no site da Nout.\nMotivo: ${t.reason}").setColor(0xFF8A00).build()
        ).setActionRow(Button.link(transcriptUrl(t),"Histórico no site"),Button.success("knt:reopen","Reabrir"),Button.danger("knt:delete","Excluir canal")).build()).await()
        // DM failure never prevents closing or the archive.
        runCatching { guild().jda.retrieveUserById(t.owner).await().openPrivateChannel().await().sendMessage("Seu atendimento #${t.id} foi encerrado. Histórico Nout: ${transcriptUrl(t)}").setAllowedMentions(emptyList()).await() }
    }
    private fun archiveLog(t: Ticket,bytes: ByteArray) {
        if(t.logMessage!=null) return
        val logs=guild().getTextChannelById(t.logs)?:error("Canal de registros indisponível. O ticket será preservado até corrigir o canal.")
        validateLogs(logs)
        val message=logs.sendMessage(MessageCreateBuilder().setAllowedMentions(emptyList()).setEmbeds(
            EmbedBuilder().setTitle("Ticket #${t.id} · Encerrado").setColor(0xFF8A00).addField("Autor","<@${t.owner}>",true)
                .addField("Categoria",t.category,true).addField("Responsável",t.assignee?.let { "<@$it>" }?:"Não assumido",true)
                .addField("Encerrado por",t.actor?.let { "<@$it>" }?:"Sistema",true).addField("Motivo",t.reason?.take(1000)?:"—",false).setTimestamp(Instant.now()).build()
        ).setActionRow(Button.link(transcriptUrl(t),"Histórico no site Nout")).addFiles(FileUpload.fromData(bytes,"nout-ticket-${t.id}.html")).build()).await()
        storage.logged(t.id,message.id)
    }
    private fun transcriptUrl(t: Ticket): String = "${t.site}/tickets/${storage.transcriptToken(t.id)?:error("Histórico ainda não está pronto.")}"
    private fun export(t: Ticket): ByteArray {
        val c=channel(t); val messages=mutableListOf<TranscriptMessage>(); var before: String?=null
        while(true) {
            val batch=if(before==null) c.history.retrievePast(100).await() else c.getHistoryBefore(before,100).await().retrievedHistory
            if(batch.isEmpty()) break
            batch.forEach { m -> messages.add(TranscriptMessage(m.id,m.author.name,m.author.id,m.timeCreated.toInstant(),m.contentRaw,m.attachments.map { it.url },m.embeds.map { listOfNotNull(it.title,it.description,it.fields.joinToString("\n") { f -> "${f.name}: ${f.value}" }).joinToString("\n") },m.isEdited)) }
            check(messages.size<=TicketTranscript.MAX_MESSAGES) { "Ticket acima de 10.000 mensagens. O canal foi preservado; a equipe deve exportar antes de excluir." }
            before=batch.minBy { it.idLong }.id
            if(batch.size<100) break
        }
        return TicketTranscript.render(t,messages)
    }
    private fun history(t: Ticket,member: Member,hook: InteractionHook) {
        check(TicketRules.canClose(member.id,t.owner,staff(member,t))) { "Apenas autor e equipe podem exportar o histórico." }
        if(t.state=="closed"||t.state=="deleted") {
            hook.sendMessage("Histórico HTML preservado no site da Nout.").addActionRow(Button.link(transcriptUrl(t),"Abrir histórico")).await()
        } else {
            check(t.state=="open") { "Aguarde a conclusão da operação atual." }
            hook.sendMessage("Prévia HTML do atendimento em andamento. O link no site será liberado ao encerrar.").addFiles(FileUpload.fromData(export(t),"nout-ticket-${t.id}-previa.html")).await()
        }
    }
    private fun reopen(t: Ticket,member: Member,hook: InteractionHook) {
        check(staff(member,t)) { "Apenas a equipe pode reabrir atendimentos." }
        check(t.state=="closed"||t.state=="reopening") { "O ticket não está fechado." }
        if(t.state=="closed") check(storage.transition(t.id,"closed","reopening",member.id,"Atendimento reaberto")) { "Ticket em atualização." }
        completeReopen(storage.byId(t.id)!!); reply(hook,"Ticket reaberto. O histórico no site será atualizado no próximo encerramento.")
    }
    private fun completeReopen(t: Ticket) {
        permissions(t,true); storage.clearLog(t.id); storage.finish(t.id,"reopening","open")
        notice(t,"Atendimento reaberto pela equipe. O link do histórico ficará disponível ao encerrar novamente.")
        welcome(storage.byId(t.id)!!,channel(t))
    }
    private fun delete(t: Ticket,member: Member,hook: InteractionHook) {
        check(staff(member,t)&&t.state=="closed") { "Apenas a equipe pode excluir um ticket fechado." }
        check(storage.transcript(t.id)!=null&&t.logMessage!=null) { "Exclusão bloqueada: o histórico precisa estar salvo e registrado." }
        // Include any final administrative messages before the irreversible channel deletion.
        val finalBytes=export(t); storage.saveTranscript(t.id,finalBytes); storage.clearLog(t.id)
        archiveLog(storage.byId(t.id)!!,finalBytes)
        check(storage.transition(t.id,"closed","deleting",member.id,"Exclusão confirmada do canal")) { "Ticket em atualização." }
        reply(hook,"Exclusão confirmada. O histórico permanece no site e no canal de registros.")
        completeDelete(storage.byId(t.id)!!)
    }
    private fun completeDelete(t: Ticket) {
        check(storage.transcript(t.id)!=null&&t.logMessage!=null) { "O histórico precisa estar salvo antes da exclusão." }
        t.channel?.let { guild().getTextChannelById(it)?.delete()?.reason("Ticket #${t.id}: exclusão confirmada, histórico salvo")?.await() }
        storage.finish(t.id,"deleting","deleted")
    }
    private fun recover(guild: Guild) {
        storage.pending().filter { Instant.now().epochSecond-it.updated.epochSecond>60 }.forEach { pending -> runCatching { locked(pending.id) {
            val t=storage.byId(pending.id)?:return@locked
            when(t.state) {
                "creating" -> {
                    val channel=guild.textChannels.firstOrNull { it.topic?.startsWith("kn-ticket:${t.id}|")==true }
                    if(channel!=null) { if(storage.bind(t.id,channel.id)) welcome(storage.byId(t.id)!!,channel) }
                    else if(Instant.now().epochSecond-t.created.epochSecond>600) storage.finish(t.id,"creating","failed")
                }
                "closing" -> completeClose(t)
                "reopening" -> completeReopen(t)
                "deleting" -> completeDelete(t)
            }
        } }.onFailure { plugin.logger.warning("Ticket #${pending.id} aguarda recuperação. Confira permissões/canal de registros; use /ticket reparar se necessário.") } }
    }
    fun close() { timer.shutdownNow(); io.shutdownNow(); client=null }
    companion object {
        val threadPermissions=listOf(Permission.CREATE_PUBLIC_THREADS,Permission.CREATE_PRIVATE_THREADS,Permission.MESSAGE_SEND_IN_THREADS)
        val readPermissions=listOf(Permission.VIEW_CHANNEL,Permission.MESSAGE_HISTORY)
        val participantPermissions=readPermissions+listOf(Permission.MESSAGE_SEND,Permission.MESSAGE_ATTACH_FILES,Permission.MESSAGE_EMBED_LINKS)
        val botPermissions=arrayOf(Permission.VIEW_CHANNEL,Permission.MANAGE_CHANNEL,Permission.MANAGE_PERMISSIONS,Permission.MESSAGE_SEND,Permission.MESSAGE_HISTORY,Permission.MESSAGE_ATTACH_FILES,Permission.MESSAGE_EMBED_LINKS)
    }
}

