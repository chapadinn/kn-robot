package dev.kn.robot.welcome

import java.sql.DriverManager
import java.util.UUID
import kotlin.test.*

class WelcomeStorageTest {
    private fun storage(): WelcomeStorage {
        val url = "jdbc:h2:mem:${UUID.randomUUID()};MODE=MySQL;DB_CLOSE_DELAY=-1"
        return WelcomeStorage { DriverManager.getConnection(url) }.also { it.initialize() }
    }

    @Test fun `defaults are disabled and settings survive reload independently per guild`() {
        val db = storage()
        assertEquals(WelcomeSettings(), db.read("123456789012345678"))
        val config = WelcomeSettings(true, "223456789012345678", "Olá {usuario}! 🎉", true, "323456789012345678")
        db.save("123456789012345678", config)
        db.initialize()
        assertEquals(config, db.read("123456789012345678"))
        assertEquals(WelcomeSettings(), db.read("423456789012345678"))
        db.save("123456789012345678", config.copy(enabled = false))
        assertFalse(db.read("123456789012345678").enabled)
        assertTrue(db.read("123456789012345678").roleEnabled)
    }

    @Test fun `invalid activation never replaces saved configuration`() {
        val db = storage()
        assertFailsWith<IllegalArgumentException> { db.save("123", WelcomeSettings(enabled = true)) }
        assertFailsWith<IllegalArgumentException> { db.save("123", WelcomeSettings(roleEnabled = true)) }
        assertFailsWith<IllegalArgumentException> { db.save("123", WelcomeSettings(message = " ")) }
        assertEquals(WelcomeSettings(), db.read("123"))
    }

    @Test fun `placeholders render once and output fits Discord message limit`() {
        val config = WelcomeSettings(message = "{usuario} | {nome} | {servidor} | {membros}")
        assertEquals("<@123> | {servidor} | Nout | 42", config.render("123", "{servidor}", "Nout", 42))
        assertTrue(WelcomeSettings(message = "{servidor}".repeat(150)).render("123", "Nout", "a".repeat(100), 42).length <= 2000)
    }
}
