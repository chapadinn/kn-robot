package dev.kn.robot.tickets

import java.sql.Connection
import java.sql.ResultSet
import java.sql.Statement
import java.time.Instant

class TicketStorage(private val connect: () -> Connection) {
    fun initialize() = connect().use { c ->
        listOf(
            "CREATE TABLE IF NOT EXISTS kn_dc_ticket_lock (id INT PRIMARY KEY)",
            "CREATE TABLE IF NOT EXISTS kn_dc_ticket_panels (id VARCHAR(32) PRIMARY KEY, title VARCHAR(256) NOT NULL, description TEXT NOT NULL, footer VARCHAR(1000) NOT NULL, color INT NOT NULL, button VARCHAR(80) NOT NULL, image VARCHAR(1000) NOT NULL, thumbnail VARCHAR(1000) NOT NULL, logs VARCHAR(22), open_limit INT NOT NULL, cooldown INT NOT NULL, require_linked BOOLEAN NOT NULL, enabled BOOLEAN NOT NULL, channel_id VARCHAR(22), message_id VARCHAR(22), site_url VARCHAR(500) NOT NULL)",
            "CREATE TABLE IF NOT EXISTS kn_dc_ticket_categories (panel_id VARCHAR(32) NOT NULL, category_key VARCHAR(32) NOT NULL, name VARCHAR(100) NOT NULL, description VARCHAR(100) NOT NULL, parent_id VARCHAR(22) NOT NULL, staff_roles VARCHAR(250) NOT NULL, PRIMARY KEY(panel_id,category_key))",
            "CREATE TABLE IF NOT EXISTS kn_dc_tickets (id BIGINT AUTO_INCREMENT PRIMARY KEY, request_id VARCHAR(22) NOT NULL UNIQUE, panel_id VARCHAR(32) NOT NULL, category_key VARCHAR(32) NOT NULL, owner_id VARCHAR(22) NOT NULL, subject VARCHAR(100) NOT NULL, body TEXT NOT NULL, nickname VARCHAR(32) NOT NULL, staff_roles VARCHAR(250) NOT NULL, logs_id VARCHAR(22) NOT NULL, site_url VARCHAR(500) NOT NULL, channel_id VARCHAR(22) UNIQUE, state VARCHAR(16) NOT NULL, assignee VARCHAR(22), reason VARCHAR(1000), actor VARCHAR(22), log_message VARCHAR(22), created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            "CREATE TABLE IF NOT EXISTS kn_dc_ticket_members (ticket_id BIGINT NOT NULL, user_id VARCHAR(22) NOT NULL, PRIMARY KEY(ticket_id,user_id))",
            "CREATE TABLE IF NOT EXISTS kn_dc_ticket_events (id BIGINT AUTO_INCREMENT PRIMARY KEY, ticket_id BIGINT NOT NULL, actor VARCHAR(22) NOT NULL, action VARCHAR(32) NOT NULL, detail VARCHAR(1000) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            "CREATE TABLE IF NOT EXISTS kn_dc_ticket_transcripts (ticket_id BIGINT PRIMARY KEY, access_token CHAR(64) NOT NULL UNIQUE, html MEDIUMTEXT NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)"
        ).forEach { c.exec("$it ENGINE=InnoDB DEFAULT CHARSET=utf8mb4") }
        c.ensureColumn("kn_dc_ticket_categories", "emoji", "VARCHAR(100) NOT NULL DEFAULT ''")
        c.ensureColumn("kn_dc_ticket_panels", "shop_url", "VARCHAR(512) NOT NULL DEFAULT ''")
        c.ensureColumn("kn_dc_ticket_panels", "open_emoji", "VARCHAR(100) NOT NULL DEFAULT ''")
        c.ensureColumn("kn_dc_ticket_panels", "shop_emoji", "VARCHAR(100) NOT NULL DEFAULT ''")
        c.ensureColumn("kn_dc_ticket_panels", "shop_label", "VARCHAR(80) NOT NULL DEFAULT 'Loja do servidor'")
        try { c.exec("INSERT INTO kn_dc_ticket_lock (id) VALUES (1)") } catch (e: java.sql.SQLException) { if (e.sqlState !in listOf("23000", "23505")) throw e }
    }
    private fun Connection.ensureColumn(table: String, column: String, definition: String) {
        val exists = createStatement().use { statement ->
            statement.executeQuery("SELECT * FROM $table WHERE 1=0").use { rows ->
                (1..rows.metaData.columnCount).any { rows.metaData.getColumnName(it).equals(column, true) }
            }
        }
        if (!exists) exec("ALTER TABLE $table ADD COLUMN $column $definition")
    }
    private fun <T> tx(action: (Connection) -> T): T = connect().use { c ->
        c.autoCommit = false
        try { c.rows("SELECT id FROM kn_dc_ticket_lock WHERE id=1 FOR UPDATE") { it.getInt(1) }; action(c).also { c.commit() } }
        catch (e: Exception) { c.rollback(); throw e }
    }
    fun panels(): List<TicketPanel> = connect().use { it.rows("SELECT * FROM kn_dc_ticket_panels ORDER BY id", read = ::panel) }
    fun categories(): List<TicketCategory> = connect().use { it.rows("SELECT * FROM kn_dc_ticket_categories ORDER BY panel_id,category_key") { r -> TicketCategory(r.getString("panel_id"), r.getString("category_key"), r.getString("name"), r.getString("description"), r.getString("parent_id"), split(r.getString("staff_roles")), r.getString("emoji")) } }
    fun savePanel(p: TicketPanel, create: Boolean = false) = tx { c ->
        TicketRules.panel(p)
        if (create) {
            check(c.rows("SELECT id FROM kn_dc_ticket_panels WHERE id=?", p.id) { it.getString(1) }.isEmpty()) { "Já existe um painel com esse nome." }
            check(c.rows("SELECT COUNT(*) FROM kn_dc_ticket_panels") { it.getInt(1) }.single() < 20) { "Limite de 20 painéis." }
            c.exec("INSERT INTO kn_dc_ticket_panels (id,title,description,footer,color,button,image,thumbnail,logs,open_limit,cooldown,require_linked,enabled,site_url,shop_url,shop_label,open_emoji,shop_emoji) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", p.id,p.title,p.description,p.footer,p.color,p.button,p.image,p.thumbnail,p.logs,p.limit,p.cooldown,p.requireLinked,p.enabled,p.site,p.shopUrl,p.shopLabel,p.openEmoji,p.shopEmoji)
        } else check(c.exec("UPDATE kn_dc_ticket_panels SET title=?,description=?,footer=?,color=?,button=?,image=?,thumbnail=?,logs=?,open_limit=?,cooldown=?,require_linked=?,enabled=?,site_url=?,shop_url=?,shop_label=?,open_emoji=?,shop_emoji=? WHERE id=?", p.title,p.description,p.footer,p.color,p.button,p.image,p.thumbnail,p.logs,p.limit,p.cooldown,p.requireLinked,p.enabled,p.site,p.shopUrl,p.shopLabel,p.openEmoji,p.shopEmoji,p.id) == 1) { "Painel não encontrado." }
    }
    fun publication(panel: String, channel: String, message: String) { connect().use { it.exec("UPDATE kn_dc_ticket_panels SET channel_id=?,message_id=? WHERE id=?", channel,message,panel) } }
    fun saveCategory(category: TicketCategory) = tx { c ->
        check(c.rows("SELECT id FROM kn_dc_ticket_panels WHERE id=?", category.panel) { it.getString(1) }.isNotEmpty()) { "Crie o painel primeiro." }
        CategoryEmoji.parse(category.emoji)
        val exists = c.rows("SELECT category_key FROM kn_dc_ticket_categories WHERE panel_id=? AND category_key=?", category.panel,category.key) { it.getString(1) }.isNotEmpty()
        require(category.roles.size in 1..10) { "Cada categoria precisa de 1 a 10 cargos de suporte." }
        check(exists || c.rows("SELECT COUNT(*) FROM kn_dc_ticket_categories WHERE panel_id=?", category.panel) { it.getInt(1) }.single() < 25) { "Limite de 25 categorias por painel." }
        if (exists) c.exec("UPDATE kn_dc_ticket_categories SET name=?,description=?,parent_id=?,staff_roles=?,emoji=? WHERE panel_id=? AND category_key=?", category.name,category.description,category.parent,category.roles.joinToString(","),category.emoji,category.panel,category.key)
        else c.exec("INSERT INTO kn_dc_ticket_categories (panel_id,category_key,name,description,parent_id,staff_roles,emoji) VALUES (?,?,?,?,?,?,?)", category.panel,category.key,category.name,category.description,category.parent,category.roles.joinToString(","),category.emoji)
    }
    fun removeCategory(panel: String, key: String) { connect().use { it.exec("DELETE FROM kn_dc_ticket_categories WHERE panel_id=? AND category_key=?", panel,key) } }
    fun reserve(request: String, panelId: String, categoryKey: String, owner: String, subject: String, body: String, nickname: String): Ticket = tx { c ->
        c.rows("SELECT * FROM kn_dc_tickets WHERE request_id=?", request, read=::ticket).firstOrNull()?.let { return@tx it }
        val p = c.rows("SELECT * FROM kn_dc_ticket_panels WHERE id=?", panelId, read=::panel).firstOrNull() ?: error("Painel não encontrado.")
        check(p.enabled) { "Este painel está pausado." }
        check(p.logs != null) { "A equipe precisa configurar um canal de registros antes de abrir tickets." }
        check(p.site.isNotBlank()) { "A equipe precisa configurar a URL do site para os históricos." }
        val cat = c.rows("SELECT * FROM kn_dc_ticket_categories WHERE panel_id=? AND category_key=?",panelId,categoryKey) { r -> r.getString("staff_roles") }.firstOrNull() ?: error("Categoria indisponível.")
        if (p.requireLinked) check(c.rows("SELECT uuid FROM kn_dc_links WHERE discord_id=?", owner) { it.getString(1) }.isNotEmpty()) { "Vincule sua conta Minecraft antes de abrir este ticket." }
        val count = c.rows("SELECT COUNT(*) FROM kn_dc_tickets WHERE panel_id=? AND owner_id=? AND state NOT IN ('closed','deleted','failed')",panelId,owner) { it.getInt(1) }.single()
        check(count < p.limit) { "Você já atingiu o limite de tickets abertos deste painel. Finalize o atendimento anterior." }
        val now = c.rows("SELECT CURRENT_TIMESTAMP") { it.getTimestamp(1).toInstant() }.single()
        val previous = c.rows("SELECT created_at FROM kn_dc_tickets WHERE owner_id=? ORDER BY id DESC LIMIT 1", owner) { it.getTimestamp(1).toInstant() }.firstOrNull()
        check(previous == null || now.epochSecond - previous.epochSecond >= p.cooldown) { "Aguarde ${p.cooldown} segundos entre aberturas de tickets." }
        require(subject.length in 1..100 && body.length in 1..2000 && nickname.length <= 32)
        val id = c.prepareStatement("INSERT INTO kn_dc_tickets (request_id,panel_id,category_key,owner_id,subject,body,nickname,staff_roles,logs_id,site_url,state) VALUES (?,?,?,?,?,?,?,?,?,?,'creating')", Statement.RETURN_GENERATED_KEYS).use { s ->
            listOf(request,panelId,categoryKey,owner,subject,body,nickname,cat,p.logs,p.site).forEachIndexed { i,v -> s.setObject(i+1,v) }; s.executeUpdate(); s.generatedKeys.use { it.next(); it.getLong(1) }
        }
        event(c,id,owner,"created",subject)
        c.rows("SELECT * FROM kn_dc_tickets WHERE id=?",id,read=::ticket).single()
    }
    fun byId(id: Long): Ticket? = connect().use { it.rows("SELECT * FROM kn_dc_tickets WHERE id=?",id,read=::ticket).firstOrNull() }
    fun byChannel(channel: String): Ticket? = connect().use { it.rows("SELECT * FROM kn_dc_tickets WHERE channel_id=?",channel,read=::ticket).firstOrNull() }
    fun bind(id: Long, channel: String): Boolean = connect().use { it.exec("UPDATE kn_dc_tickets SET channel_id=?,state='open',updated_at=CURRENT_TIMESTAMP WHERE id=? AND state='creating'",channel,id) == 1 }
    fun transition(id: Long, from: String, to: String, actor: String, reason: String = ""): Boolean = tx { c ->
        val changed = c.exec("UPDATE kn_dc_tickets SET state=?,actor=?,reason=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND state=?",to,actor,reason,id,from) == 1
        if (changed) event(c,id,actor,to,reason)
        changed
    }
    fun failCreation(id: Long): Boolean = connect().use {
        it.exec("UPDATE kn_dc_tickets SET state='failed',updated_at=CURRENT_TIMESTAMP WHERE id=? AND state='creating' AND channel_id IS NULL",id) == 1
    }
    fun finish(id: Long, from: String, to: String): Boolean = connect().use { it.exec("UPDATE kn_dc_tickets SET state=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND state=?",to,id,from) == 1 }
    fun claim(id: Long, user: String): Boolean = tx { c ->
        val changed = c.exec("UPDATE kn_dc_tickets SET assignee=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND state='open' AND (assignee IS NULL OR assignee=?)",user,id,user) == 1
        if (changed) event(c,id,user,"claimed","")
        changed
    }
    fun release(id: Long, actor: String, manager: Boolean): Boolean = tx { c ->
        val changed = if (manager) c.exec("UPDATE kn_dc_tickets SET assignee=NULL WHERE id=? AND state='open'",id) else c.exec("UPDATE kn_dc_tickets SET assignee=NULL WHERE id=? AND state='open' AND assignee=?",id,actor)
        if (changed == 1) event(c,id,actor,"released","")
        changed == 1
    }
    fun members(id: Long): Set<String> = connect().use { it.rows("SELECT user_id FROM kn_dc_ticket_members WHERE ticket_id=?",id) { r -> r.getString(1) }.toSet() }
    fun member(id: Long, user: String, add: Boolean, actor: String) = tx { c ->
        if (add) {
            val existing = c.rows("SELECT user_id FROM kn_dc_ticket_members WHERE ticket_id=?",id) { it.getString(1) }
            check(user in existing || existing.size < 10) { "Limite de 10 participantes adicionais." }
            if (user !in existing) c.exec("INSERT INTO kn_dc_ticket_members (ticket_id,user_id) VALUES (?,?)",id,user)
        } else c.exec("DELETE FROM kn_dc_ticket_members WHERE ticket_id=? AND user_id=?",id,user)
        event(c,id,actor,if (add) "member_added" else "member_removed",user)
    }
    fun transcript(id: Long): ByteArray? = connect().use { it.rows("SELECT html FROM kn_dc_ticket_transcripts WHERE ticket_id=?",id) { r -> r.getString(1).toByteArray(Charsets.UTF_8) }.firstOrNull() }
    fun saveTranscript(id: Long, bytes: ByteArray) = tx { c ->
        check(bytes.size <= TicketTranscript.MAX_BYTES)
        val token = c.rows("SELECT access_token FROM kn_dc_ticket_transcripts WHERE ticket_id=?",id) { it.getString(1) }.firstOrNull()
            ?: ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        c.exec("DELETE FROM kn_dc_ticket_transcripts WHERE ticket_id=?",id)
        c.exec("INSERT INTO kn_dc_ticket_transcripts (ticket_id,access_token,html) VALUES (?,?,?)",id,token,bytes.toString(Charsets.UTF_8))
    }
    fun transcriptToken(id: Long): String? = connect().use { it.rows("SELECT access_token FROM kn_dc_ticket_transcripts WHERE ticket_id=?",id) { r -> r.getString(1) }.firstOrNull() }
    fun logged(id: Long, message: String) { connect().use { it.exec("UPDATE kn_dc_tickets SET log_message=? WHERE id=?",message,id) } }
    fun clearLog(id: Long) { connect().use { it.exec("UPDATE kn_dc_tickets SET log_message=NULL WHERE id=?",id) } }
    fun rerouteLogs(id: Long,channel: String,actor: String) = tx { c ->
        c.exec("UPDATE kn_dc_tickets SET logs_id=?,log_message=NULL WHERE id=?",channel,id)
        event(c,id,actor,"logs_changed",channel)
    }
    fun pending(): List<Ticket> = connect().use { it.rows("SELECT * FROM kn_dc_tickets WHERE state IN ('creating','closing','reopening','deleting') ORDER BY id LIMIT 20",read=::ticket) }
    fun counts(): List<String> = connect().use { it.rows("SELECT state,COUNT(*) FROM kn_dc_tickets GROUP BY state") { r -> "${r.getString(1)}: ${r.getInt(2)}" } }
    private fun event(c: Connection,id: Long,actor: String,action: String,detail: String) { c.exec("INSERT INTO kn_dc_ticket_events (ticket_id,actor,action,detail) VALUES (?,?,?,?)",id,actor,action,detail.take(1000)) }
    private fun panel(r: ResultSet) = TicketPanel(r.getString("id"),r.getString("title"),r.getString("description"),r.getString("footer"),r.getInt("color"),r.getString("button"),r.getString("image"),r.getString("thumbnail"),r.getString("logs"),r.getInt("open_limit"),r.getInt("cooldown"),r.getBoolean("require_linked"),r.getBoolean("enabled"),r.getString("channel_id"),r.getString("message_id"),r.getString("site_url"),r.getString("shop_url"),r.getString("shop_label"),r.getString("open_emoji"),r.getString("shop_emoji"))
    private fun ticket(r: ResultSet) = Ticket(r.getLong("id"),r.getString("request_id"),r.getString("panel_id"),r.getString("category_key"),r.getString("owner_id"),r.getString("subject"),r.getString("body"),r.getString("nickname"),split(r.getString("staff_roles")),r.getString("logs_id"),r.getString("channel_id"),r.getString("state"),r.getString("assignee"),r.getString("reason"),r.getString("actor"),r.getString("log_message"),r.getTimestamp("created_at").toInstant(),r.getTimestamp("updated_at").toInstant(),r.getString("site_url"))
    private fun split(value: String): Set<String> = value.split(',').filter { it.isNotBlank() }.toSet()
}
private fun Connection.exec(sql: String,vararg args: Any?): Int = prepareStatement(sql).use { s -> args.forEachIndexed { i,v -> s.setObject(i+1,v) }; s.executeUpdate() }
private fun <T> Connection.rows(sql: String,vararg args: Any?,read: (ResultSet)->T): List<T> = prepareStatement(sql).use { s -> args.forEachIndexed { i,v -> s.setObject(i+1,v) }; s.executeQuery().use { r -> buildList { while(r.next()) add(read(r)) } } }

