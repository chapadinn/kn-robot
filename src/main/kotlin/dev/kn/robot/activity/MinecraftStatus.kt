package dev.kn.robot.activity

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.*
import java.net.InetSocketAddress
import java.net.Socket

data class PlayerCount(val online: Int, val max: Int)

/** Java Edition status protocol; no plugin or RCON credentials required. */
class MinecraftStatus {
    private val json = ObjectMapper()
    fun query(host: String, port: Int): PlayerCount = Socket().use { socket ->
        socket.connect(InetSocketAddress(host, port), 3000)
        socket.soTimeout = 3000
        val output = DataOutputStream(socket.getOutputStream())
        val handshake = ByteArrayOutputStream()
        DataOutputStream(handshake).apply {
            varInt(0); varInt(47)
            val address = host.toByteArray(Charsets.UTF_8)
            require(address.size <= 255)
            varInt(address.size); write(address); writeShort(port); varInt(1)
        }
        output.varInt(handshake.size()); output.write(handshake.toByteArray())
        output.varInt(1); output.varInt(0); output.flush()
        val input = DataInputStream(socket.getInputStream())
        val packetSize = input.varInt()
        require(packetSize in 2..1_048_576) { "Resposta Minecraft inválida." }
        val packet = ByteArray(packetSize); input.readFully(packet)
        val body = DataInputStream(ByteArrayInputStream(packet))
        require(body.varInt() == 0)
        val size = body.varInt()
        require(size in 1..body.available())
        val bytes = ByteArray(size); body.readFully(bytes)
        val players = json.readTree(bytes).path("players")
        require(players.path("online").isInt && players.path("max").isInt)
        PlayerCount(players.path("online").asInt(), players.path("max").asInt())
    }
}

internal fun DataOutputStream.varInt(number: Int) {
    var value = number
    do { var part = value and 127; value = value ushr 7; if (value != 0) part = part or 128; writeByte(part) } while (value != 0)
}

internal fun DataInputStream.varInt(): Int {
    var result = 0
    repeat(5) { index ->
        val part = readUnsignedByte()
        result = result or ((part and 127) shl (index * 7))
        if (part and 128 == 0) return result
    }
    error("VarInt inválido.")
}
