package dev.kn.robot.tickets

import java.sql.DriverManager
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.test.*

class TicketStorageTest {
    private data class Db(val storage: TicketStorage,val url: String)
    private fun database(limit: Int = 1,linked: Boolean = false): Db {
        val url="jdbc:h2:mem:${UUID.randomUUID()};MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
        val connection={ DriverManager.getConnection(url) }
        connection().use { c -> c.createStatement().use { it.execute("CREATE TABLE kn_dc_links (uuid VARCHAR(36), discord_id VARCHAR(22))") } }
        val s=TicketStorage(connection); s.initialize()
        s.savePanel(TicketPanel("suporte",logs="999",limit=limit,requireLinked=linked,site="https://nout.example"),true)
        s.saveCategory(TicketCategory("suporte","compras","Compras","Ajuda com compras","100",setOf("200")))
        return Db(s,url)
    }
    @Test fun `category emoji persists and initialization is repeatable`() {
        val db = database()
        val category = db.storage.categories().single()
        assertEquals("", category.emoji)
        db.storage.saveCategory(category.copy(emoji = "🛒"))
        db.storage.initialize()
        assertEquals("🛒", db.storage.categories().single().emoji)
        db.storage.saveCategory(category.copy(emoji = "<:suporte:123456789012345678>"))
        assertEquals("<:suporte:123456789012345678>", db.storage.categories().single().emoji)
        db.storage.saveCategory(category.copy(emoji = ""))
        assertEquals("", db.storage.categories().single().emoji)
    }
    @Test fun `rejected creation frees limit without failing a bound channel`() {
        val db = database()
        val first = reserve(db.storage)
        assertTrue(db.storage.failCreation(first.id))
        assertEquals("failed", db.storage.byId(first.id)!!.state)
        DriverManager.getConnection(db.url).use { c -> c.createStatement().use { it.executeUpdate("UPDATE kn_dc_tickets SET created_at=DATEADD('SECOND',-500,CURRENT_TIMESTAMP)") } }
        val next = reserve(db.storage, "102")
        assertTrue(db.storage.bind(next.id, "12345"))
        assertFalse(db.storage.failCreation(next.id))
        assertEquals("open", db.storage.byId(next.id)!!.state)
    }
    private fun reserve(s: TicketStorage,request: String="101",owner: String="300") = s.reserve(request,"suporte","compras",owner,"Meu VIP","Preciso de ajuda com minha compra","Player")
    @Test fun `panel and category round trip preserve visual fields and settings`() {
        val s=database().storage
        val p=s.panels().single().copy(title="Painel personalizado",color=0xFF8A00,image="https://example.com/banner.png",limit=3,
            shopUrl="https://example.com/loja",shopLabel="Visitar loja")
        s.savePanel(p); assertEquals(p,s.panels().single())
        s.publication(p.id,"400","500"); assertEquals("500",s.panels().single().message)
        assertFailsWith<IllegalStateException> { s.savePanel(p,true) }
        s.saveCategory(s.categories().single().copy(roles=setOf("200","201")))
        assertEquals(setOf("200","201"),s.categories().single().roles)
        s.removeCategory("suporte","compras"); assertTrue(s.categories().isEmpty())
    }
    @Test fun `duplicate interaction is idempotent and ticket settings are snapshotted`() {
        val s=database().storage; val t=reserve(s)
        assertEquals(t.id,reserve(s).id)
        s.saveCategory(s.categories().single().copy(roles=setOf("201")))
        s.savePanel(s.panels().single().copy(logs="888",site="https://other.example"))
        assertEquals(setOf("200"),s.byId(t.id)!!.roles); assertEquals("999",s.byId(t.id)!!.logs)
        assertEquals("https://nout.example",s.byId(t.id)!!.site)
    }
    @Test fun `parallel opens enforce one active ticket across connections`() {
        val s=database().storage; val pool=Executors.newFixedThreadPool(2); val barrier=CyclicBarrier(2)
        try {
            val results=pool.invokeAll((1..2).map { n -> Callable { barrier.await(); runCatching { reserve(s,"10$n") }.isSuccess } })
            assertEquals(1,results.count { it.get() })
        } finally { pool.shutdownNow() }
    }
    @Test fun `disabled panel and missing site or logs prevent reservations`() {
        val s=database().storage; val p=s.panels().single()
        s.savePanel(p.copy(enabled=false)); assertFailsWith<IllegalStateException> { reserve(s) }
        s.savePanel(p.copy(logs=null)); assertFailsWith<IllegalStateException> { reserve(s) }
        s.savePanel(p.copy(site="")); assertFailsWith<IllegalStateException> { reserve(s) }
    }
    @Test fun `linked requirement is enforced by database`() {
        val s=database(linked=true).storage
        assertFailsWith<IllegalStateException> { reserve(s) }
    }
    @Test fun `state transitions and claims reject stale operations`() {
        val s=database().storage; val t=reserve(s)
        assertTrue(s.bind(t.id,"400")); assertFalse(s.bind(t.id,"401"))
        assertTrue(s.claim(t.id,"500")); assertFalse(s.claim(t.id,"501"))
        assertFalse(s.release(t.id,"501",false)); assertTrue(s.release(t.id,"501",true))
        assertTrue(s.transition(t.id,"open","closing","300","Resolvido"))
        assertFalse(s.claim(t.id,"500")); assertFalse(s.transition(t.id,"open","closing","500"))
        assertEquals(1,s.pending().size)
        assertTrue(s.finish(t.id,"closing","closed")); assertTrue(s.pending().isEmpty())
        assertEquals("Resolvido",s.byChannel("400")!!.reason)
    }
    @Test fun `closed tickets release limit but cooldown still applies`() {
        val db=database(); val s=db.storage; val t=reserve(s)
        s.bind(t.id,"400"); s.transition(t.id,"open","closing","300"); s.finish(t.id,"closing","closed")
        assertFailsWith<IllegalStateException> { reserve(s,"102") }
        DriverManager.getConnection(db.url).use { c -> c.createStatement().use { it.executeUpdate("UPDATE kn_dc_tickets SET created_at=TIMESTAMP '2020-01-01 00:00:00'") } }
        assertNotEquals(t.id,reserve(s,"102").id)
    }
    @Test fun `transcript token is unguessable and stable across updates and deletion`() {
        val s=database().storage; val t=reserve(s)
        s.saveTranscript(t.id,"<html>primeiro</html>".toByteArray()); val token=s.transcriptToken(t.id)!!
        assertTrue(token.matches(Regex("[a-f0-9]{64}")))
        s.saveTranscript(t.id,"<html>segundo</html>".toByteArray()); assertEquals(token,s.transcriptToken(t.id))
        assertEquals("<html>segundo</html>",s.transcript(t.id)!!.toString(Charsets.UTF_8))
        s.bind(t.id,"400"); s.transition(t.id,"open","closing","300"); s.finish(t.id,"closing","closed")
        s.logged(t.id,"500"); s.transition(t.id,"closed","deleting","200"); s.finish(t.id,"deleting","deleted")
        assertEquals(token,s.transcriptToken(t.id)); assertNotNull(s.transcript(t.id))
    }
    @Test fun `participants are unique and bounded`() {
        val s=database().storage; val t=reserve(s)
        (1..10).forEach { s.member(t.id,"$it",true,"200") }
        s.member(t.id,"1",true,"200"); assertEquals(10,s.members(t.id).size)
        assertFailsWith<IllegalStateException> { s.member(t.id,"11",true,"200") }
        s.member(t.id,"1",false,"200"); assertEquals(9,s.members(t.id).size)
    }
    @Test fun `renderer escapes content and produces self contained branded HTML`() {
        val s=database().storage; val t=reserve(s)
        val bytes=TicketTranscript.render(t,listOf(TranscriptMessage("1001","<script>bad</script>","300",Instant.now(),"<img src=x onerror=alert(1)> & senha",listOf("javascript:alert(1)","https://cdn.discordapp.com/file.png?x=1&y=2"),listOf("<b>embed</b>"),false)))
        val html=bytes.toString(Charsets.UTF_8)
        assertTrue(html.contains("data:image/png;base64,")); assertTrue(html.contains("--brand:#ff8a00"))
        assertFalse(html.contains("<script>")); assertFalse(html.contains("<img src=x")); assertFalse(html.contains("javascript:alert"))
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;")); assertTrue(html.contains("x=1&amp;y=2"))
        assertTrue(html.contains("NOUT MC"))
        assertTrue(html.contains("class=\"attachment-image\""))
        assertTrue(html.contains("src=\"https://cdn.discordapp.com/file.png?x=1&amp;y=2\""))
    }
    @Test fun `sample transcript is generated for visual review`() {
        val s=database().storage; val t=reserve(s).copy(id=1042,owner="123456789012345678",reason="VIP entregue e confirmado pelo jogador",actor="987654321098765432")
        val messages=listOf(
            TranscriptMessage("1001","STARG","123456789012345678",Instant.parse("2026-11-03T21:30:00Z"),"Olá! Comprei o VIP e ainda não recebi os benefícios no servidor.",emptyList(),emptyList(),false),
            TranscriptMessage("1002","Equipe Nout","987654321098765432",Instant.parse("2026-11-03T21:32:00Z"),"Oi, STARG! Já conferimos seu pedido. Entre no servidor com o mesmo nickname da compra para receber seu VIP.",emptyList(),emptyList(),false),
            TranscriptMessage("1003","STARG","123456789012345678",Instant.parse("2026-11-03T21:35:00Z"),"Recebi certinho, obrigado pela ajuda!",emptyList(),emptyList(),false))
        java.io.File("build/preview").mkdirs(); java.io.File("build/preview/nout-ticket-1042.html").writeBytes(TicketTranscript.render(t,messages))
    }
    @Test fun `staff authorization and input validation fail closed`() {
        assertFalse(TicketRules.isStaff(false,setOf("public"),setOf("support")))
        assertTrue(TicketRules.isStaff(false,setOf("support"),setOf("support")))
        assertTrue(TicketRules.isStaff(true,emptySet(),emptySet()))
        assertFalse(TicketRules.canClose("other","owner",false)); assertTrue(TicketRules.canClose("owner","owner",false))
        assertEquals("https://nout.example",TicketRules.site("https://nout.example/"))
        assertFailsWith<IllegalArgumentException> { TicketRules.site("https://nout.example/tickets") }
        assertFailsWith<IllegalArgumentException> { TicketRules.site("javascript:alert(1)") }
        assertFailsWith<IllegalArgumentException> { TicketRules.color("red;}") }
        assertFailsWith<IllegalArgumentException> { TicketRules.key("../secret") }
    }
    @Test fun `slash command payloads respect Discord builder validation`() {
        assertEquals("ticket",TicketCommands.ticket().toData().getString("name"))
        assertEquals("ticketconfig",TicketCommands.config().toData().getString("name"))
    }
}
