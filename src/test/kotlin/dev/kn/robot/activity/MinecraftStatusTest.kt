package dev.kn.robot.activity

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class MinecraftStatusTest {
    private fun server(response: ByteArray, action: (Int) -> Unit) {
        ServerSocket(0).use { server ->
            server.soTimeout = 5000
            val executor = Executors.newSingleThreadExecutor()
            try {
                val task = executor.submit {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = DataInputStream(socket.getInputStream())
                        val handshake = ByteArray(input.varInt()); input.readFully(handshake)
                        assertEquals(1, input.varInt()); assertEquals(0, input.varInt())
                        socket.getOutputStream().apply { write(response); flush() }
                    }
                }
                action(server.localPort)
                task.get(5, TimeUnit.SECONDS)
            } finally { executor.shutdownNow() }
        }
    }
    @Test fun `reads player counts from a real status response`() {
        val json = """{"players":{"online":23,"max":200}}""".toByteArray()
        val body = ByteArrayOutputStream()
        DataOutputStream(body).apply { varInt(0); varInt(json.size); write(json) }
        val packet = ByteArrayOutputStream()
        DataOutputStream(packet).apply { varInt(body.size()); write(body.toByteArray()) }
        server(packet.toByteArray()) { port -> assertEquals(PlayerCount(23, 200), MinecraftStatus().query("127.0.0.1", port)) }
    }
    @Test fun `rejects an oversized response before allocating its body`() {
        val packet = ByteArrayOutputStream()
        DataOutputStream(packet).varInt(2_000_000)
        server(packet.toByteArray()) { port -> assertFailsWith<IllegalArgumentException> { MinecraftStatus().query("127.0.0.1", port) } }
    }
}
