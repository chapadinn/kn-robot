package dev.kn.robot.welcome

import net.dv8tion.jda.api.Permission
import net.dv8tion.jda.api.entities.channel.ChannelType
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions
import net.dv8tion.jda.api.interactions.commands.OptionType
import net.dv8tion.jda.api.interactions.commands.build.Commands
import net.dv8tion.jda.api.interactions.commands.build.OptionData
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData

object WelcomeCommands {
    fun welcome() = Commands.slash("welcome", "Configure as boas-vindas para novos membros")
        .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
        .addSubcommands(
            SubcommandData("configurar", "Configure canal, mensagem e ativação").addOptions(
                OptionData(OptionType.CHANNEL, "canal", "Canal de boas-vindas", false).setChannelTypes(ChannelType.TEXT),
                OptionData(OptionType.STRING, "mensagem", "Use {usuario}, {nome}, {servidor}, {membros} e \\n", false).setMaxLength(1500),
                OptionData(OptionType.BOOLEAN, "ativo", "Ativar ou pausar boas-vindas", false)),
            SubcommandData("status", "Veja a configuração atual"),
            SubcommandData("testar", "Envie uma prévia privada sem publicar no canal"))

    fun autorole() = Commands.slash("autorole", "Configure o cargo automático de novos membros")
        .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MANAGE_SERVER))
        .addSubcommands(
            SubcommandData("configurar", "Escolha o cargo e ative ou pause a atribuição").addOptions(
                OptionData(OptionType.ROLE, "cargo", "Cargo atribuído a novos membros humanos", false),
                OptionData(OptionType.BOOLEAN, "ativo", "Ativar ou pausar cargo automático", false)),
            SubcommandData("status", "Veja a configuração atual"))
}
