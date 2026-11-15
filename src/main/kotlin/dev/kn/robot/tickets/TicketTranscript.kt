package dev.kn.robot.tickets

import java.net.URI
import java.time.Instant

data class TranscriptMessage(val id: String, val author: String, val authorId: String, val time: Instant,
    val text: String, val attachments: List<String>, val embeds: List<String>, val edited: Boolean)
object TicketTranscript {
    const val MAX_MESSAGES = 10_000
    const val MAX_BYTES = 4 * 1024 * 1024
    private val logo by lazy { java.util.Base64.getEncoder().encodeToString(TicketTranscript::class.java.getResourceAsStream("/branding/nout-mc-logo.png")!!.use { it.readBytes() }) }
    fun render(ticket: Ticket, messages: List<TranscriptMessage>): ByteArray {
        require(messages.size <= MAX_MESSAGES) { "Histórico acima de 10.000 mensagens. Preserve o canal e exporte pela equipe." }
        val html = buildString {
            append("<!doctype html><html lang=\"pt-BR\"><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data: 'self' https://cdn.discordapp.com https://media.discordapp.net; style-src 'unsafe-inline'\"><title>Ticket #${ticket.id} · NOUT MC</title>")
            append("<style id=\"nout-theme\">:root{--brand:#ff8a00;--accent:#ffc247;--page:#0b0a10}</style>")
            append("<style>*{box-sizing:border-box}body{background:var(--page);color:#f9f5ef;font:15px 'Trebuchet MS',Arial,sans-serif;margin:0}nav{border-bottom:1px solid #ffffff18;padding:18px max(6%,calc((100% - 1080px)/2));display:flex;align-items:center;gap:12px;background:#100d0a}nav img{width:58px;height:58px;object-fit:contain}nav b{letter-spacing:.15em;font-size:13px}nav span{margin-left:auto;color:var(--accent);font-size:11px;letter-spacing:.1em}main{max-width:1080px;margin:54px auto;padding:0 24px}.eyebrow{font-size:10px;letter-spacing:.17em;color:var(--accent);font-weight:bold}h1{font-size:clamp(32px,6vw,60px);letter-spacing:-.04em;margin:14px 0}h1 em{color:var(--brand);font-style:normal}.attachment-image{display:block;max-width:100%;max-height:600px;height:auto;object-fit:contain;border-radius:8px;margin-top:12px}article{border:1px solid #ffffff14;background:#16131b;border-radius:8px;padding:20px;margin:12px 0}small{color:#b2abae;font-size:12px}pre{white-space:pre-wrap;overflow-wrap:anywhere;font:inherit;line-height:1.8}header{border:1px solid #ffc24733;border-top:3px solid var(--brand);padding:28px;border-radius:8px;background:linear-gradient(135deg,#211b16,#14111b);margin:28px 0}a{color:var(--accent);overflow-wrap:anywhere}footer{padding:24px 0;border-top:1px solid #ffffff18;margin-top:40px;color:#b2abae;font-size:12px;line-height:1.8}.author{display:flex;gap:8px;flex-wrap:wrap;align-items:center}.avatar{width:32px;height:32px;border-radius:8px;background:#30251b;display:grid;place-items:center;color:var(--accent)}.notice{display:inline-block;color:#79ddb0;border:1px solid #79ddb044;background:#79ddb00d;padding:8px 12px;font-size:11px;border-radius:5px}@media(max-width:600px){main{margin-top:32px}nav span{display:none}header,article{padding:18px}}@media print{body{background:white;color:#111}nav,header,article{background:white;color:#111}small,footer{color:#444}article{break-inside:avoid}}</style><body>")
            append("<nav><img alt=\"Logo NOUT MC\" src=\"data:image/png;base64,$logo\"><b>NOUT MC</b><span>CENTRAL DE ATENDIMENTO</span></nav><main><span class=\"eyebrow\">SUPORTE · REGISTRO DA CONVERSA</span><h1>Cada conversa,<br><em>bem cuidada.</em></h1><span class=\"notice\">Registro preservado · Ticket #${ticket.id}</span>")
            append("<header><span class=\"eyebrow\">TICKET #${ticket.id}</span><h2>${TicketRules.html(ticket.subject)}</h2><small>Autor: ${TicketRules.html(ticket.owner)} · Categoria: ${TicketRules.html(ticket.category)} · Abertura: ${ticket.created}</small>")
            append("<pre>${TicketRules.html(ticket.body)}</pre><p>Nickname: ${TicketRules.html(ticket.nickname.ifBlank { "Não informado" })}</p><p>Encerramento: ${TicketRules.html(ticket.reason ?: "Exportação durante o atendimento")} · Responsável: ${TicketRules.html(ticket.actor ?: "—")}</p></header>")
            messages.sortedBy { it.id.toULong() }.forEach { m ->
                append("<article><div class=\"author\"><span class=\"avatar\">${TicketRules.html(m.author.take(1))}</span><b>${TicketRules.html(m.author)}</b> <small>${TicketRules.html(m.authorId)} · ${m.time}${if (m.edited) " · editada" else ""}</small></div><pre>${TicketRules.html(m.text)}</pre>")
                m.embeds.forEach { append("<pre>${TicketRules.html(it)}</pre>") }
                m.attachments.forEach { url ->
                    val safe = runCatching { URI(url).scheme == "https" }.getOrDefault(false)
                    val image = runCatching { val uri = URI(url)
                        uri.scheme == "https" && uri.userInfo == null && uri.host in setOf("cdn.discordapp.com", "media.discordapp.net") &&
                            uri.path.lowercase(java.util.Locale.ROOT).let { path -> listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".avif").any { path.endsWith(it) } }
                    }.getOrDefault(false)
                    if (image) append("<a rel=\"noreferrer noopener\" href=\"${TicketRules.html(url)}\"><img class=\"attachment-image\" src=\"${TicketRules.html(url)}\" alt=\"Imagem anexada\" loading=\"lazy\" referrerpolicy=\"no-referrer\"></a>")
                    if (safe) append("<p>Anexo: <a rel=\"noreferrer noopener\" href=\"${TicketRules.html(url)}\">${TicketRules.html(url)}</a></p>")
                }
                append("</article>")
            }
            append("<footer><b>NOUT MC · Grandes aventuras começam com uma boa comunidade.</b><br>${messages.size} mensagens · Horários UTC.<br>Este registro contém uma conversa de suporte. Compartilhe o link apenas com pessoas autorizadas. Anexos são referências ao Discord e podem expirar. Mensagens apagadas antes da exportação não estão disponíveis.</footer></main></body></html>")
        }.toByteArray(Charsets.UTF_8)
        require(html.size <= MAX_BYTES) { "Histórico acima de 4 MB. O canal foi preservado; solicite exportação à equipe." }
        return html
    }
}
