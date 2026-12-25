package com.shield.afr.adb

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class AdbPacket(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val payload: ByteArray = ByteArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AdbPacket) return false
        return command == other.command &&
            arg0 == other.arg0 &&
            arg1 == other.arg1 &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = command
        result = 31 * result + arg0
        result = 31 * result + arg1
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

object AdbProtocol {
    const val A_CNXN = 0x4e584e43 // "CNXN"
    const val A_AUTH = 0x48545541 // "AUTH"
    const val A_OPEN = 0x4e45504f // "OPEN"
    const val A_OKAY = 0x59414b4f // "OKAY"
    const val A_WRTE = 0x45545257 // "WRTE"
    const val A_CLSE = 0x45534c43 // "CLSE"

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val CONNECT_VERSION = 0x01000000
    const val MAX_DATA = 256 * 1024
    const val HEADER_SIZE = 24
    const val MAX_PAYLOAD_GUARD = 1024 * 1024

    fun checksum(payload: ByteArray): Int {
        var sum = 0
        for (b in payload) {
            sum += (b.toInt() and 0xFF)
        }
        return sum
    }

    fun encodePacket(packet: AdbPacket): ByteArray {
        val len = packet.payload.size
        val buf = ByteBuffer.allocate(HEADER_SIZE + len).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(packet.command)
        buf.putInt(packet.arg0)
        buf.putInt(packet.arg1)
        buf.putInt(len)
        buf.putInt(checksum(packet.payload))
        buf.putInt(packet.command xor -1)
        if (len > 0) {
            buf.put(packet.payload)
        }
        return buf.array()
    }

    fun writePacket(out: OutputStream, packet: AdbPacket) {
        out.write(encodePacket(packet))
        out.flush()
    }

    fun readPacket(input: InputStream): AdbPacket {
        val header = readFully(input, HEADER_SIZE)
        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = buf.int
        val arg0 = buf.int
        val arg1 = buf.int
        val dataLength = buf.int
        val dataChecksum = buf.int
        val magic = buf.int

        if (magic != (command xor -1)) {
            throw IllegalStateException(
                "Cabecera ADB inválida: cmd=0x${command.toUInt().toString(16)}, magic=0x${magic.toUInt().toString(16)}"
            )
        }
        if (dataLength < 0 || dataLength > MAX_PAYLOAD_GUARD) {
            throw IllegalStateException("Longitud de payload ADB fuera de rango: $dataLength")
        }

        val payload = if (dataLength > 0) readFully(input, dataLength) else ByteArray(0)
        // Nota: algunas versiones nuevas de adbd usan skip-checksum (0); si no es 0 lo validamos
        if (dataChecksum != 0 && checksum(payload) != dataChecksum) {
            throw IllegalStateException("Checksum ADB inválido")
        }
        return AdbPacket(command, arg0, arg1, payload)
    }

    fun connectPacket(identity: String = "host::\u0000"): AdbPacket {
        return AdbPacket(
            command = A_CNXN,
            arg0 = CONNECT_VERSION,
            arg1 = MAX_DATA,
            payload = identity.toByteArray(Charsets.UTF_8)
        )
    }

    fun authSignaturePacket(signature: ByteArray): AdbPacket =
        AdbPacket(A_AUTH, AUTH_SIGNATURE, 0, signature)

    fun authPublicKeyPacket(pubKeyPayload: ByteArray): AdbPacket =
        AdbPacket(A_AUTH, AUTH_RSAPUBLICKEY, 0, pubKeyPayload)

    fun openPacket(localId: Int, destination: String): AdbPacket {
        val payload = (destination + "\u0000").toByteArray(Charsets.UTF_8)
        return AdbPacket(A_OPEN, localId, 0, payload)
    }

    fun okayPacket(localId: Int, remoteId: Int): AdbPacket =
        AdbPacket(A_OKAY, localId, remoteId)

    fun closePacket(localId: Int, remoteId: Int): AdbPacket =
        AdbPacket(A_CLSE, localId, remoteId)

    fun commandName(cmd: Int): String = when (cmd) {
        A_CNXN -> "CNXN"
        A_AUTH -> "AUTH"
        A_OPEN -> "OPEN"
        A_OKAY -> "OKAY"
        A_WRTE -> "WRTE"
        A_CLSE -> "CLSE"
        else -> "0x${cmd.toUInt().toString(16)}"
    }

    private fun readFully(input: InputStream, size: Int): ByteArray {
        val buffer = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(buffer, offset, size - offset)
            if (read < 0) {
                throw EOFException("Conexión ADB cerrada inesperadamente ($offset/$size bytes)")
            }
            offset += read
        }
        return buffer
    }
}
