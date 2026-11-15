package dev.kn.robot.tickets

import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.channel.ChannelType
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.interactions.commands.build.OptionData
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData

object TicketCommands {
    private fun text(name: String, description: String, required: Boolean = true, max: Int = 100) = OptionData(OptionType.STRING,name,description,required).setMaxLength(max)
    private fun panel() = text("painel","Identificador do painel, exemplo: suporte",max=32)
    private fun channel(name: String, description: String, type: ChannelType, required: Boolean = true) = OptionData(OptionType.CHANNEL,name,description,required).setChannelTypes(type)
    fun config() = Commands.slash("ticketconfig","Configure os painéis e categorias de atendimento")
        .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
        .addSubcommands(
            SubcommandData("painel","Crie um painel com o texto padrão da Nout").addOptions(panel()),
            SubcommandData("editar","Personalize o texto e visual do painel").addOptions(panel(),
                text("titulo","Título do painel",false,256),text("descricao","Descrição; use \\n para quebra de linha",false,4000),
                text("cor","Cor hexadecimal, exemplo #68F4E2",false,7),text("botao","Texto do botão de abertura",false,80),
                text("rodape","Rodapé do painel",false,1000),text("imagem","URL HTTPS da imagem ou remover",false,1000),text("miniatura","URL HTTPS da miniatura ou remover",false,1000),
                text("loja","URL HTTPS da loja ou remover",false,512),text("botao-loja","Texto do botão da loja",false,80),text("emoji-ticket","Emoji do botão de ticket ou remover",false,100),text("emoji-loja","Emoji do botão da loja ou remover",false,100)),
            SubcommandData("configurar","Defina logs, site, limites e requisitos").addOptions(panel(),
                channel("logs","Canal privado que receberá os históricos",ChannelType.TEXT,false),text("site","Origem do site, exemplo https://nout.com",false,500),
                OptionData(OptionType.INTEGER,"limite","Tickets simultâneos por pessoa neste painel (1–5)",false).setRequiredRange(1,5),
                OptionData(OptionType.INTEGER,"intervalo","Segundos entre aberturas (10–3600)",false).setRequiredRange(10,3600),
                OptionData(OptionType.BOOLEAN,"vinculado","Exigir conta Minecraft vinculada",false),OptionData(OptionType.BOOLEAN,"ativo","Habilitar ou pausar novas aberturas",false)),
            SubcommandData("categoria","Adicione ou atualize uma categoria de atendimento").addOptions(panel(),text("id","Identificador, exemplo compras",max=32),
                text("nome","Nome exibido ao jogador"),channel("destino","Categoria Discord para os canais privados",ChannelType.CATEGORY),
                OptionData(OptionType.ROLE,"cargo","Cargo da equipe responsável",true),text("descricao","Descrição curta da opção",false),
                text("emoji","Emoji como 🛒, <:nome:ID> ou remover",false)),
            SubcommandData("emoji","Altere somente o emoji de uma categoria").addOptions(panel(),text("categoria","Identificador da categoria",max=32),
                text("emoji","Emoji como 🛒, <:nome:ID> ou remover")),
            SubcommandData("equipe","Adicione ou remova cargos de uma categoria").addOptions(panel(),text("categoria","Identificador da categoria",max=32),
                OptionData(OptionType.ROLE,"cargo","Cargo de suporte",true),text("acao","adicionar ou remover").addChoice("Adicionar","adicionar").addChoice("Remover","remover")),
            SubcommandData("remover-categoria","Retire uma categoria do menu; preserva tickets existentes").addOptions(panel(),text("id","Identificador da categoria",max=32)),
            SubcommandData("publicar","Publique ou atualize o painel em um canal").addOptions(panel(),channel("canal","Canal para publicar o painel",ChannelType.TEXT)),
            SubcommandData("listar","Mostre painéis, categorias e configurações"),
            SubcommandData("verificar","Verifique as permissões antes de publicar").addOptions(panel())
        )
    fun ticket() = Commands.slash("ticket","Gerencie este atendimento")
        .addSubcommands(
            SubcommandData("ajuda","Veja os comandos de atendimento"),
            SubcommandData("info","Mostre os dados deste ticket"),
            SubcommandData("assumir","Assuma o atendimento deste ticket"),
            SubcommandData("liberar","Libere o atendimento para outra pessoa da equipe"),
            SubcommandData("fechar","Encerre e preserve o histórico").addOptions(text("motivo","Motivo do encerramento",false,1000)),
            SubcommandData("reabrir","Reabra um ticket fechado"),
            SubcommandData("adicionar","Adicione um participante").addOption(OptionType.USER,"usuario","Pessoa que participará do atendimento",true),
            SubcommandData("remover","Remova um participante adicional").addOption(OptionType.USER,"usuario","Participante que será removido",true),
            SubcommandData("historico","Obtenha o histórico HTML com a identidade da Nout"),
            SubcommandData("reparar","Gerentes: recupere controles ou redirecione logs de uma operação pendente")
                .addOptions(channel("logs","Novo canal privado de registros, se o anterior foi removido",ChannelType.TEXT,false)),
            SubcommandData("excluir","Exclua o canal fechado após confirmar; mantém o histórico")
        )
}

