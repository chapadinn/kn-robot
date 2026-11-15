package dev.kn.robot.welcome

data class WelcomeSettings(
    val enabled: Boolean = false,
    val channel: String = "",
    val message: String = "Bem-vindo(a), {usuario}, ao **{servidor}**! Agora somos {membros} membros. 🎉",
    val roleEnabled: Boolean = false,
    val role: String = ""
) {
    fun validate() {
        require(message.isNotBlank() && message.length <= 1500) { "A mensagem precisa ter de 1 a 1500 caracteres." }
        require(!enabled || channel.matches(Regex("[0-9]{16,22}"))) { "Escolha um canal para ativar as boas-vindas." }
        require(!roleEnabled || role.matches(Regex("[0-9]{16,22}"))) { "Escolha um cargo para ativar o cargo automático." }
    }

    fun render(user: String, name: String, guild: String, members: Int): String {
        // One pass keeps placeholders in user/server names as literal text.
        val values = mapOf("usuario" to "<@$user>", "nome" to name, "servidor" to guild, "membros" to members.toString())
        return Regex("\\{(usuario|nome|servidor|membros)}").replace(message) { values.getValue(it.groupValues[1]) }.take(2000)
    }
}
