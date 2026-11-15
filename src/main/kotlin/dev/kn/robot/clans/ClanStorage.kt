package dev.kn.robot.clans

import dev.kn.robot.RobotContext
import java.util.UUID

internal class ClanStorage(private val context: RobotContext) {
    fun initialize() {
        context.openConnection().use { connection ->
            connection.createStatement().use {
                it.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS robot_clan_confirmations (
                      id CHAR(36) PRIMARY KEY,
                      applicant VARCHAR(20) NOT NULL,
                      pending_applicant VARCHAR(20) UNIQUE,
                      name VARCHAR(80) NOT NULL,
                      leader VARCHAR(32) NOT NULL,
                      members INT NOT NULL,
                      invite VARCHAR(160) NOT NULL,
                      announcement VARCHAR(20) NOT NULL,
                      status VARCHAR(12) NOT NULL DEFAULT 'pending',
                      reviewer VARCHAR(20),
                      created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                    )
                """.trimIndent())
            }
        }
    }

    fun create(form: ClanForm): String? {
        val id = UUID.randomUUID().toString()
        return context.openConnection().use { connection ->
            connection.prepareStatement("""
                INSERT INTO robot_clan_confirmations
                (id,applicant,pending_applicant,name,leader,members,invite,announcement)
                VALUES (?,?,?,?,?,?,?,?)
            """.trimIndent()).use {
                listOf(id, form.applicant, form.applicant, form.name, form.leader, form.members, form.invite, form.announcement)
                    .forEachIndexed { index, value -> it.setObject(index + 1, value) }
                try { it.executeUpdate(); id }
                catch (error: java.sql.SQLException) { if (error.errorCode == 1062) null else throw error }
            }
        }
    }

    fun discard(id: String) = context.openConnection().use { connection ->
        connection.prepareStatement("DELETE FROM robot_clan_confirmations WHERE id=? AND status='pending'").use {
            it.setString(1, id)
            it.executeUpdate()
        }
    }

    fun decide(id: String, reviewer: String, status: String): ClanForm? = context.openConnection().use { connection ->
        connection.prepareStatement("""
            UPDATE robot_clan_confirmations SET status=?, reviewer=?, pending_applicant=NULL
            WHERE id=? AND status='pending'
        """.trimIndent()).use {
            it.setString(1, status)
            it.setString(2, reviewer)
            it.setString(3, id)
            if (it.executeUpdate() != 1) return null
        }
        connection.prepareStatement("SELECT * FROM robot_clan_confirmations WHERE id=?").use {
            it.setString(1, id)
            it.executeQuery().use { row ->
                check(row.next())
                ClanForm(row.getString("applicant"), row.getString("name"), row.getString("leader"),
                    row.getInt("members"), row.getString("invite"), row.getString("announcement"))
            }
        }
    }
}

internal data class ClanForm(
    val applicant: String, val name: String, val leader: String,
    val members: Int, val invite: String, val announcement: String
)
