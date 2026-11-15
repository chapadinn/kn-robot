package dev.kn.robot.activity

import dev.kn.robot.RobotSettings
import net.dv8tion.jda.api.JDA
import net.dv8tion.jda.api.OnlineStatus
import net.dv8tion.jda.api.entities.Activity
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class BotActivity(private val settings: RobotSettings, private val jda: JDA, private val panel: StatusPanel) : AutoCloseable {
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "KN-Robot-Activity").apply { isDaemon = true } }
    private val minecraft = MinecraftStatus()
    private val logger = java.util.logging.Logger.getLogger(BotActivity::class.java.name)
    private var panelFailed = false
    fun start() {
        timer.scheduleWithFixedDelay({
            if (jda.status == JDA.Status.CONNECTED) {
                val count = runCatching { minecraft.query(settings.minecraftHost, settings.minecraftPort) }.getOrNull()
                val text = count?.let { settings.activity.replace("{online}", it.online.toString()).replace("{max}", it.max.toString()) }
                    ?: "Servidor indisponível | Nout"
                runCatching { jda.presence.setPresence(if (count == null) OnlineStatus.IDLE else OnlineStatus.ONLINE, Activity.watching(text.take(128))) }
                try {
                    panel.update(count?.online, count?.max)
                    panelFailed = false
                } catch (error: Exception) {
                    if (!panelFailed) logger.warning("Painel de status indisponível: ${error.message}")
                    panelFailed = true
                }
            }
        }, 0, settings.interval, TimeUnit.SECONDS)
    }
    override fun close() { timer.shutdownNow() }
}
