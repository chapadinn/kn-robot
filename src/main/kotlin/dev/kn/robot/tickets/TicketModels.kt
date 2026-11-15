package dev.kn.robot.tickets

import java.time.Instant

data class TicketPanel(
    val id: String, val title: String = "Está com alguma dúvida, fale com nosso suporte já.",
    val description: String = "Se está com dúvida ou algum problema, você está no canal certo!\n\nCrie um ticket clicando no **botão abaixo** e escolha sua categoria de suporte para falar com nossa equipe.",
    val footer: String = "A equipe Nout agradece por entrar em contato!", val color: Int = 0x68F4E2,
    val button: String = "Abra um ticket", val image: String = "", val thumbnail: String = "",
    val logs: String? = null, val limit: Int = 1, val cooldown: Int = 120, val requireLinked: Boolean = false,
    val enabled: Boolean = true, val channel: String? = null, val message: String? = null, val site: String = "",
    val shopUrl: String = "", val shopLabel: String = "Loja do servidor", val openEmoji: String = "", val shopEmoji: String = ""
)
data class TicketCategory(val panel: String, val key: String, val name: String, val description: String,
    val parent: String, val roles: Set<String>, val emoji: String = "")
data class Ticket(val id: Long, val request: String, val panel: String, val category: String, val owner: String,
    val subject: String, val body: String, val nickname: String, val roles: Set<String>, val logs: String,
    val channel: String?, val state: String, val assignee: String?, val reason: String?, val actor: String?,
    val logMessage: String?, val created: Instant, val updated: Instant, val site: String = "")


