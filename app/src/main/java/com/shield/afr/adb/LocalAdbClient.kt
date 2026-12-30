package com.shield.afr.adb

import com.shield.afr.data.AdbState
import com.shield.afr.data.LogStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Minimal ADB client (TCP and RSA) for 127.0.0.1:5555.
 * Runs shell commands one at a time over a single connection to avoid races.
 */
class LocalAdbClient(
    keyDir: File,
    private val host: String = "127.0.0.1",
    private val port: Int = 5555
) {
    private val keyStore = AdbKeyStore(keyDir)
    private val ioMutex = Mutex()
    private val nextLocalId = AtomicInteger(1)

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var input: InputStream? = null
    @Volatile
    private var output: OutputStream? = null

    private val _state = MutableStateFlow(AdbState.DISCONNECTED)
    val state: StateFlow<AdbState> = _state.asStateFlow()

    private val _detail = MutableStateFlow("")
    val detail: StateFlow<String> = _detail.asStateFlow()

    val isConnected: Boolean
        get() = _state.value == AdbState.CONNECTED && socket?.isClosed == false

    suspend fun ensureConnected(): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            if (isConnected) return@withLock true
            connectLocked()
        }
    }

    suspend fun forceReconnect(): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            closeLocked()
            connectLocked()
        }
    }

    suspend fun shell(command: String, timeoutMs: Int = 8_000): Result<String> =
        withContext(Dispatchers.IO) {
            ioMutex.withLock<Result<String>> {
                if (!isConnected) {
                    val ok = connectLocked()
                    if (!ok) {
                        return@withLock Result.failure<String>(
                            IllegalStateException("Not connected (${_state.value.label})")
                        )
                    }
                }
                val s = socket ?: return@withLock Result.failure<String>(IllegalStateException("No socket"))
                val inStream = input ?: return@withLock Result.failure<String>(IllegalStateException("No input"))
                val outStream = output ?: return@withLock Result.failure<String>(IllegalStateException("No output"))

                try {
                    s.soTimeout = timeoutMs
                    val localId = nextLocalId.getAndIncrement()
                    var remoteId = 0
                    var opened = false
                    val buffer = ByteArrayOutputStream()

                    AdbProtocol.writePacket(outStream, AdbProtocol.openPacket(localId, "shell:$command"))

                    while (true) {
                        val packet = AdbProtocol.readPacket(inStream)
                        when (packet.command) {
                            AdbProtocol.A_OKAY -> {
                                if (packet.arg1 == localId) {
                                    remoteId = packet.arg0
                                    opened = true
                                }
                            }
                            AdbProtocol.A_WRTE -> {
                                if (packet.arg1 == localId) {
                                    if (remoteId == 0) remoteId = packet.arg0
                                    if (packet.payload.isNotEmpty()) {
                                        buffer.write(packet.payload)
                                    }
                                    AdbProtocol.writePacket(
                                        outStream,
                                        AdbProtocol.okayPacket(localId, remoteId)
                                    )
                                }
                            }
                            AdbProtocol.A_CLSE -> {
                                if (packet.arg1 == localId || (remoteId != 0 && packet.arg0 == remoteId)) {
                                    if (remoteId != 0 && opened) {
                                        try {
                                            AdbProtocol.writePacket(
                                                outStream,
                                                AdbProtocol.closePacket(localId, remoteId)
                                            )
                                        } catch (_: Exception) {
                                            // A failed close reply does not matter
                                        }
                                    }
                                    return@withLock Result.success(buffer.toString(Charsets.UTF_8.name()))
                                }
                            }
                            else -> {
                                // Ignore packets from another stream
                            }
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    Result.failure<String>(IllegalStateException("Stream ADB finalizado"))
                } catch (e: Exception) {
                    val msg = e.message ?: e.javaClass.simpleName
                    LogStore.warn("Command failed ('$command'): $msg")
                    closeLocked()
                    setState(AdbState.ERROR, msg)
                    Result.failure<String>(e)
                }
            }
        }

    fun close() {
        closeLocked()
        setState(AdbState.DISCONNECTED, "")
    }

    private fun connectLocked(): Boolean {
        setState(AdbState.CONNECTING, "$host:$port")
        return try {
            val s = Socket()
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            s.soTimeout = HANDSHAKE_TIMEOUT_MS
            val inStream = s.getInputStream()
            val outStream = s.getOutputStream()

            socket = s
            input = inStream
            output = outStream

            AdbProtocol.writePacket(outStream, AdbProtocol.connectPacket())

            var sentSignature = false
            var sentPublicKey = false

            while (true) {
                val packet = AdbProtocol.readPacket(inStream)
                when (packet.command) {
                    AdbProtocol.A_CNXN -> {
                        val banner = String(packet.payload, Charsets.UTF_8).trim('\u0000')
                        s.soTimeout = 10_000
                        setState(AdbState.CONNECTED, banner.ifBlank { "$host:$port" })
                        LogStore.ok("Connected to the Shield ($host:$port)")
                        return true
                    }
                    AdbProtocol.A_AUTH -> {
                        if (packet.arg0 != AdbProtocol.AUTH_TOKEN) {
                            throw IllegalStateException("AUTH inesperado: ${packet.arg0}")
                        }
                        if (!sentSignature) {
                            sentSignature = true
                            val sig = keyStore.signToken(packet.payload)
                            AdbProtocol.writePacket(outStream, AdbProtocol.authSignaturePacket(sig))
                        } else if (!sentPublicKey) {
                            sentPublicKey = true
                            // Allow a long wait while the person chooses "Always allow" on the TV
                            s.soTimeout = USER_AUTH_TIMEOUT_MS
                            setState(AdbState.WAITING_AUTH, "Choose 'Always allow' on the TV")
                            LogStore.warn("Waiting for you to approve debugging on the TV")
                            val pubPayload = keyStore.getAdbPublicKeyPayload()
                            AdbProtocol.writePacket(
                                outStream,
                                AdbProtocol.authPublicKeyPacket(pubPayload)
                            )
                        } else {
                            throw IllegalStateException("The Shield refused debugging access")
                        }
                    }
                    else -> {
                        throw IllegalStateException(
                            "Unexpected reply while connecting: ${AdbProtocol.commandName(packet.command)}"
                        )
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            false
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            closeLocked()
            val nextState = if (msg.contains("Connection refused", ignoreCase = true)) {
                AdbState.ERROR
            } else {
                AdbState.ERROR
            }
            setState(nextState, msg)
            LogStore.err("Connection failed ($host:$port): $msg")
            false
        }
    }

    private fun closeLocked() {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        input = null
        output = null
    }

    private fun setState(newState: AdbState, newDetail: String) {
        _state.value = newState
        _detail.value = newDetail
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val USER_AUTH_TIMEOUT_MS = 120_000
    }
}
