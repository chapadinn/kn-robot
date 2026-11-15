package dev.kn.robot

import dev.kn.robot.clans.ClanSystem
import dev.kn.robot.activity.BotActivity
import dev.kn.robot.activity.StatusPanel
import dev.kn.robot.tickets.TicketSystem
import dev.kn.robot.commands.RobotStatus
import dev.kn.robot.commands.ClearCommand
import dev.kn.robot.welcome.WelcomeSystem
import dev.kn.robot.giveaways.GiveawaySystem
import net.dv8tion.jda.api.JDABuilder
import net.dv8tion.jda.api.requests.GatewayIntent
import net.dv8tion.jda.api.utils.MemberCachePolicy
import java.nio.file.Path
import java.nio.file.Files

fun main(args: Array<String>) {
    val path = Path.of(args.firstOrNull() ?: "config.properties")
    if (!Files.exists(path)) {
        RobotContext::class.java.getResourceAsStream("/config.properties")!!.use { Files.copy(it, path) }
        println("Configuração criada em $path. Preencha banco e Discord e inicie novamente.")
        return
    }
    val context = RobotContext(RobotSettings.read(path))
    val tickets = TicketSystem(context)
    tickets.initialize()
    val welcome = WelcomeSystem(context)
    welcome.initialize()
    val status = RobotStatus(context, tickets.storage)
    val giveaways = GiveawaySystem(context)
    val clear = ClearCommand(context)
    val clans = ClanSystem(context)
    val client = try {
        JDABuilder.createDefault(context.settings.token)
            .enableIntents(GatewayIntent.MESSAGE_CONTENT, GatewayIntent.GUILD_MEMBERS)
            .setMemberCachePolicy(MemberCachePolicy.DEFAULT.or(MemberCachePolicy.PENDING))
            .addEventListeners(tickets, status, welcome, giveaways, clear, clans).setAutoReconnect(true).build()
    } catch (e: Exception) { tickets.close(); status.close(); welcome.close(); giveaways.close(); clans.close(); throw e }
    val activity = BotActivity(context.settings, client, StatusPanel(context.settings, client, path))
    Runtime.getRuntime().addShutdownHook(Thread { activity.close(); status.close(); welcome.close(); giveaways.close(); clans.close(); tickets.close(); client.shutdownNow() })
    try {
        client.awaitReady()
        require(client.getGuildById(context.settings.guild) != null) { "O bot precisa entrar no Discord configurado." }
        tickets.ready(client)
        status.register(client)
        clear.register(client)
        clans.register(client)
        welcome.register(client)
        giveaways.start(client)
        activity.start()
        context.logger.info("KN-Robot conectado. Tickets e atividade iniciados.")
    } catch (e: Exception) {
        activity.close(); status.close(); welcome.close(); giveaways.close(); clans.close(); tickets.close(); client.shutdownNow()
        throw e
    }
}

