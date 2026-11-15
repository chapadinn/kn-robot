package dev.kn.robot.giveaways

import dev.kn.robot.RobotContext
import dev.kn.robot.RobotSettings
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class GiveawayStorageTest {
    @Test fun `round robin prizes and persistent drawing with reroll`() {
        val url = "jdbc:h2:mem:${UUID.randomUUID()};MODE=MySQL;DB_CLOSE_DELAY=-1"
        val settings = RobotSettings("", "", url, "sa", "", "", 25565, 30, "")
        val storage = GiveawayStorage(RobotContext(settings))
        storage.initialize()
        storage.initialize()
        val g = Giveaway("test", "1", "2", "Nout", listOf("A", "B", "C", "D", "E"), 4,
            Instant.now().epochSecond + 300, false, "")
        assertEquals(listOf("A", "E"), g.prizesFor(0))
        assertEquals(listOf("B"), g.prizesFor(1))
        assertEquals(g.prizes, g.copy(slots = 1).prizesFor(0))
        storage.create(g)
        assertEquals(0L, storage.participantCount(g.id))
        for (user in 1..6) storage.updateEntry(g.id, user.toString(), true)
        assertEquals("Você já está participando.", storage.updateEntry(g.id, "1", true))
        assertEquals(6L, storage.participantCount(g.id))
        storage.updateEntry(g.id, "6", false)
        assertEquals(5L, storage.participantCount(g.id))
        val first = storage.resolve(g.id, early = true).result!!
        assertEquals(4, first.filterNotNull().toSet().size)
        assertEquals(false, "6" in first)
        assertEquals(first, storage.resolve(g.id).result)
        assertFailsWith<IllegalStateException> { storage.updateEntry(g.id, "7", true) }
        val second = storage.resolve(g.id, reroll = 0).result!!
        assertNotEquals(first[0], second[0])
        assertEquals(first.drop(1), second.drop(1))
        assertFailsWith<IllegalStateException> { storage.resolve(g.id, reroll = 0) }
    }
}
