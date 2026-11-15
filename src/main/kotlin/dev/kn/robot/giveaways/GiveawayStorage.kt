package dev.kn.robot.giveaways

import dev.kn.robot.RobotContext
import java.security.SecureRandom
import java.sql.Connection
import java.sql.ResultSet
import java.time.Instant
import java.util.Collections

internal data class Giveaway(
    val id: String, val channel: String, val message: String, val title: String,
    val prizes: List<String>, val slots: Int, val ends: Long, val linked: Boolean,
    val image: String, val result: List<String?>? = null
) {
    fun prizesFor(position: Int) = prizes.filterIndexed { index, _ -> index % slots == position }
}

internal class GiveawayStorage(private val context: RobotContext) {
    private val random = SecureRandom()

    fun initialize() = context.openConnection().use { db ->
        db.update("""CREATE TABLE IF NOT EXISTS kn_robot_giveaways (
            id VARCHAR(32) PRIMARY KEY, channel_id VARCHAR(22) NOT NULL, message_id VARCHAR(22) NOT NULL,
            title VARCHAR(200) NOT NULL, prizes TEXT NOT NULL, slots INT NOT NULL, ends BIGINT NOT NULL,
            linked BOOLEAN NOT NULL, image VARCHAR(512) NOT NULL, result VARCHAR(120),
            drawn TEXT, dirty BOOLEAN NOT NULL DEFAULT TRUE
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4""")
        db.update("""CREATE TABLE IF NOT EXISTS kn_robot_giveaway_entries (
            giveaway_id VARCHAR(32) NOT NULL, user_id VARCHAR(22) NOT NULL,
            PRIMARY KEY (giveaway_id, user_id),
            FOREIGN KEY (giveaway_id) REFERENCES kn_robot_giveaways(id)
        ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4""")
    }

    fun create(g: Giveaway) = context.openConnection().use { db ->
        db.update("INSERT INTO kn_robot_giveaways (id,channel_id,message_id,title,prizes,slots,ends,linked,image) VALUES (?,?,?,?,?,?,?,?,?)",
            g.id, g.channel, g.message, g.title, g.prizes.joinToString("\n"), g.slots, g.ends, g.linked, g.image)
    }

    fun pending(): List<String> = context.openConnection().use { db ->
        db.query("SELECT id FROM kn_robot_giveaways WHERE dirty=TRUE OR (result IS NULL AND ends<=?) ORDER BY ends LIMIT 30",
            Instant.now().epochSecond) { it.getString(1) }
    }

    fun published(id: String) = context.openConnection().use { db ->
        db.update("UPDATE kn_robot_giveaways SET dirty=FALSE WHERE id=?", id)
    }

    fun participantCount(id: String): Long = context.openConnection().use { db ->
        db.query("SELECT COUNT(*) FROM kn_robot_giveaway_entries WHERE giveaway_id=?", id) { it.getLong(1) }.single()
    }

    fun updateEntry(id: String, user: String, join: Boolean): String = transaction { db ->
        val g = load(db, id)
        check(g.result == null && g.ends > Instant.now().epochSecond) { "As inscrições já encerraram." }
        if (!join) {
            if (db.update("DELETE FROM kn_robot_giveaway_entries WHERE giveaway_id=? AND user_id=?", id, user) == 0) {
                return@transaction "Você ainda não estava participando."
            }
            db.update("UPDATE kn_robot_giveaways SET dirty=TRUE WHERE id=?", id)
            return@transaction "Você saiu do sorteio."
        }
        if (g.linked) check(db.query("SELECT discord_id FROM kn_dc_links WHERE discord_id=?", user) { it.getString(1) }.isNotEmpty()) {
            "Vincule sua conta Minecraft antes de participar."
        }
        if (db.query("SELECT user_id FROM kn_robot_giveaway_entries WHERE giveaway_id=? AND user_id=?", id, user) { it.getString(1) }.isNotEmpty()) {
            return@transaction "Você já está participando."
        }
        db.update("INSERT INTO kn_robot_giveaway_entries (giveaway_id,user_id) VALUES (?,?)", id, user)
        db.update("UPDATE kn_robot_giveaways SET dirty=TRUE WHERE id=?", id)
        "Você está participando do sorteio!"
    }

    fun resolve(id: String, early: Boolean = false, reroll: Int? = null): Giveaway = transaction { db ->
        val g = load(db, id)
        if (reroll == null && (g.result != null || (!early && g.ends > Instant.now().epochSecond))) return@transaction g
        val eligible = if (g.linked) {
            db.query("""SELECT e.user_id FROM kn_robot_giveaway_entries e
                INNER JOIN kn_dc_links l ON l.discord_id=e.user_id WHERE e.giveaway_id=?""", id) { it.getString(1) }
        } else db.query("SELECT user_id FROM kn_robot_giveaway_entries WHERE giveaway_id=?", id) { it.getString(1) }
        val used = db.query("SELECT drawn FROM kn_robot_giveaways WHERE id=?", id) {
            it.getString(1).orEmpty().split(',').filter(String::isNotEmpty)
        }.single().toMutableList()
        val candidates = eligible.filterNot(used.toHashSet()::contains).toMutableList()
        val result = if (reroll == null) {
            Collections.shuffle(candidates, random)
            List(g.slots) { candidates.getOrNull(it) }
        } else {
            check(g.result != null && reroll in g.result.indices) { "Encerre o sorteio e informe uma colocação válida." }
            check(candidates.isNotEmpty()) { "Sem novos participantes elegíveis para essa vaga." }
            g.result.toMutableList().apply { this[reroll] = candidates[random.nextInt(candidates.size)] }
        }
        used.addAll(result.filterNotNull().filterNot(used.toHashSet()::contains))
        db.update("UPDATE kn_robot_giveaways SET result=?,drawn=?,dirty=TRUE WHERE id=?",
            result.joinToString(",") { it.orEmpty() }, used.joinToString(","), id)
        g.copy(result = result)
    }

    private fun load(db: Connection, id: String) =
        db.query("SELECT * FROM kn_robot_giveaways WHERE id=? FOR UPDATE", id) { r ->
            Giveaway(id, r.getString("channel_id"), r.getString("message_id"), r.getString("title"),
                r.getString("prizes").lines(), r.getInt("slots"), r.getLong("ends"),
                r.getBoolean("linked"), r.getString("image"), r.getString("result")?.split(',')?.map { it.ifEmpty { null } })
        }.singleOrNull() ?: error("Sorteio não encontrado.")

    private fun <T> transaction(action: (Connection) -> T): T = context.openConnection().use { db ->
        db.autoCommit = false
        try { action(db).also { db.commit() } }
        catch (error: Exception) { db.rollback(); throw error }
    }

    private fun Connection.update(sql: String, vararg args: Any?) = prepareStatement(sql).use { statement ->
        args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
        statement.executeUpdate()
    }

    private fun <T> Connection.query(sql: String, vararg args: Any?, map: (ResultSet) -> T) =
        prepareStatement(sql).use { statement ->
            args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
            statement.executeQuery().use { rows -> buildList { while (rows.next()) add(map(rows)) } }
        }
}
