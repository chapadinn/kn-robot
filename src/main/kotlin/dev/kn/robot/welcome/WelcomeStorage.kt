package dev.kn.robot.welcome

import java.sql.Connection

class WelcomeStorage(private val connect: () -> Connection) {
    fun initialize() = connect().use { c ->
        val mysql = c.metaData.databaseProductName.let { it.contains("mysql", true) || it.contains("mariadb", true) }
        c.createStatement().use {
            it.executeUpdate("CREATE TABLE IF NOT EXISTS kn_robot_welcome (guild_id VARCHAR(22) PRIMARY KEY, enabled BOOLEAN NOT NULL, channel_id VARCHAR(22) NOT NULL, welcome_message TEXT NOT NULL, role_enabled BOOLEAN NOT NULL, role_id VARCHAR(22) NOT NULL)" +
                if (mysql) " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci" else "")
        }
        if (mysql) {
            val needsUpgrade = c.createStatement().use { s ->
                s.executeQuery("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='kn_robot_welcome' AND CHARACTER_SET_NAME IS NOT NULL AND CHARACTER_SET_NAME<>'utf8mb4'").use { it.next(); it.getInt(1) > 0 }
            }
            if (needsUpgrade) c.createStatement().use {
                it.executeUpdate("ALTER TABLE kn_robot_welcome CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
            }
        }
    }

    fun read(guild: String): WelcomeSettings = connect().use { c ->
        c.prepareStatement("SELECT * FROM kn_robot_welcome WHERE guild_id=?").use { s ->
            s.setString(1, guild)
            s.executeQuery().use { r ->
                if (!r.next()) WelcomeSettings() else WelcomeSettings(r.getBoolean("enabled"), r.getString("channel_id"),
                    r.getString("welcome_message"), r.getBoolean("role_enabled"), r.getString("role_id"))
            }
        }
    }

    @Synchronized fun save(guild: String, settings: WelcomeSettings) {
        settings.validate()
        connect().use { c ->
            c.autoCommit = false
            try {
                val exists = c.prepareStatement("SELECT guild_id FROM kn_robot_welcome WHERE guild_id=?").use { s ->
                    s.setString(1, guild); s.executeQuery().use { it.next() }
                }
                val sql = if (exists) "UPDATE kn_robot_welcome SET enabled=?,channel_id=?,welcome_message=?,role_enabled=?,role_id=? WHERE guild_id=?"
                    else "INSERT INTO kn_robot_welcome (enabled,channel_id,welcome_message,role_enabled,role_id,guild_id) VALUES (?,?,?,?,?,?)"
                c.prepareStatement(sql).use { s ->
                    s.setBoolean(1, settings.enabled); s.setString(2, settings.channel); s.setString(3, settings.message)
                    s.setBoolean(4, settings.roleEnabled); s.setString(5, settings.role); s.setString(6, guild); s.executeUpdate()
                }
                c.commit()
            } catch (e: Exception) { c.rollback(); throw e }
        }
    }
}
