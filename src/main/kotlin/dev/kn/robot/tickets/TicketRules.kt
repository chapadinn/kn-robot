package dev.kn.robot.tickets

import java.net.URI

object TicketRules {
    fun key(value: String): String = value.lowercase(java.util.Locale.ROOT).also {
        require(it.matches(Regex("[a-z0-9_-]{1,32}"))) { "Use um identificador de até 32 letras minúsculas, números, _ ou -." }
    }
    fun color(value: String): Int = value.removePrefix("#").also {
        require(it.matches(Regex("[a-fA-F0-9]{6}"))) { "Cor inválida. Exemplo: #68F4E2." }
    }.toInt(16)
    fun url(value: String): String {
        if (value == "remover") return ""
        require(value.length <= 1000 && runCatching { val u = URI(value); u.scheme == "https" && u.host != null && u.userInfo == null }.getOrDefault(false)) { "Use uma URL HTTPS ou remover." }
        return value
    }
    fun site(value: String): String = value.trimEnd('/').also { text ->
        val u = runCatching { URI(text) }.getOrNull()
        require(text.length <= 500 && u != null && (u.scheme == "https" || (u.scheme == "http" && u.host in listOf("localhost", "127.0.0.1"))) && u.host != null && u.userInfo == null && u.rawQuery == null && u.rawFragment == null && u.path.isNullOrEmpty()) { "Informe a origem do site, como https://seusite.com, sem caminho." }
    }
    fun panel(p: TicketPanel) {
        key(p.id)
        require(p.title.length in 1..256 && p.description.length in 1..4000 && p.footer.length <= 1000 && p.button.length in 1..80) { "Título: 1–256; descrição: 1–4000; rodapé: até 1000; botão: 1–80 caracteres." }
        require(p.title.length + p.description.length + p.footer.length <= 5500) { "O painel ultrapassa o limite de texto." }
        require(p.shopLabel.isNotBlank() && p.shopLabel.length <= 80) { "O texto do botão da loja deve ter de 1 a 80 caracteres." }
        require(p.shopUrl.length <= 512 && (p.shopUrl.isEmpty() || url(p.shopUrl) == p.shopUrl)) { "Informe uma URL HTTPS para a loja com até 512 caracteres." }
        require(p.limit in 1..5 && p.cooldown in 10..3600)
    }
    fun isStaff(administrator: Boolean, memberRoles: Set<String>, ticketRoles: Set<String>): Boolean = administrator || memberRoles.any { it in ticketRoles }
    fun canClose(user: String, owner: String, staff: Boolean) = user == owner || staff
    fun html(text: String): String = buildString { text.forEach { append(when (it) { '&' -> "&amp;"; '<' -> "&lt;"; '>' -> "&gt;"; '"' -> "&quot;"; '\'' -> "&#39;"; else -> it.toString() }) } }
}

