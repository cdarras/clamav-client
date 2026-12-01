package xyz.capybara.clamav

import xyz.capybara.clamav.commands.Command
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory
import kotlin.concurrent.thread
import xyz.capybara.clamav.connection.Connector
import xyz.capybara.clamav.connection.TcpConnector

/**
 * Minimal fake ClamAV daemon listening on the loopback interface, for unit tests.
 *
 * Each connection carries one command. The [respond] function returns the response to send back,
 * or `null` to simulate a hung daemon (no response until the client closes the connection).
 *
 * With a [maxStreamLength], an INSTREAM larger than this limit is answered like clamd does: the error is sent
 * and the connection is closed without reading the rest of the stream.
 */
class FakeClamd(
    private val maxStreamLength: Long? = null,
    private val respond: (Request) -> String? = { FakeClamd.defaultResponse(it) }
) : AutoCloseable {

    class Request(val command: String, val chunks: List<ByteArray>) {
        val streamContent: ByteArray
            get() = chunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
    }

    private val serverSocket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())

    val port: Int
        get() = serverSocket.localPort

    val address: InetSocketAddress
        get() = InetSocketAddress(InetAddress.getLoopbackAddress(), port)

    val requests: MutableList<Request> = CopyOnWriteArrayList()

    /** Builder of a client connected to this fake daemon. */
    fun clientBuilder(): ClamavClient.Builder = ClamavClient.builder().address(address)

    internal val connector: Connector
        get() = TcpConnector(address.hostString, port, Duration.ZERO, SocketFactory.getDefault())

    init {
        thread(isDaemon = true, name = "fake-clamd-acceptor") {
            while (!serverSocket.isClosed) {
                val socket = try {
                    serverSocket.accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true, name = "fake-clamd-connection") {
                    try {
                        socket.use { handle(it) }
                    } catch (e: IOException) {
                        // the client closed the connection early (e.g. timeout test): nothing to do
                    }
                }
            }
        }
    }

    private fun handle(socket: Socket) {
        val input = DataInputStream(socket.getInputStream())
        val prefixByte = input.read()
        if (prefixByte == -1) return // connection opened and closed without a command (isReachable)
        val prefix = prefixByte.toChar()
        val terminator = if (prefix == 'z') 0 else '\n'.code

        val commandBytes = generateSequence { input.read() }
            .takeWhile { it != terminator && it != -1 }
            .map { it.toByte() }
            .toList()
            .toByteArray()
        val command = String(commandBytes, StandardCharsets.UTF_8)

        val chunks = mutableListOf<ByteArray>()
        if (command == "INSTREAM") {
            var streamLength = 0L
            while (true) {
                val length = input.readInt()
                if (length == 0) break
                streamLength += length
                if (maxStreamLength != null && streamLength > maxStreamLength) {
                    requests += Request(command, chunks)
                    socket.getOutputStream().apply {
                        write("$SIZE_LIMIT_RESPONSE\u0000".toByteArray(StandardCharsets.UTF_8))
                        flush()
                    }
                    return // closes the connection with unread data, as clamd does
                }
                chunks += ByteArray(length).also { input.readFully(it) }
            }
        }

        val request = Request(command, chunks)
        requests += request

        val response = respond(request)
        if (response == null) {
            // Hung daemon: wait until the client gives up and closes the connection
            while (input.read() != -1) { /* discard */ }
            return
        }
        socket.getOutputStream().apply {
            write(response.toByteArray(StandardCharsets.UTF_8))
            write(terminator)
            flush()
        }
    }

    override fun close() = serverSocket.close()

    companion object {
        const val SIZE_LIMIT_RESPONSE = "INSTREAM size limit exceeded. ERROR"

        const val VERSION_COMMANDS_RESPONSE = "ClamAV 1.4.2/27000/Tue Dec  1 08:00:00 2026| COMMANDS: " +
                "SCAN QUIT RELOAD PING CONTSCAN VERSIONCOMMANDS VERSION END SHUTDOWN MULTISCAN FILDES STATS " +
                "IDSESSION INSTREAM DETSTATSCLEAR DETSTATS ALLMATCHSCAN"

        fun defaultResponse(request: Request): String? = when (request.command) {
            "VERSIONCOMMANDS" -> VERSION_COMMANDS_RESPONSE
            "PING" -> "PONG"
            "VERSION" -> "ClamAV 1.4.2/27000/Tue Dec  1 08:00:00 2026"
            "INSTREAM" -> "stream: OK"
            else -> "UNKNOWN COMMAND"
        }
    }
}

/** Sends a command to the fake daemon through a real TCP connection. */
internal fun <T> Command<T>.sendTo(clamd: FakeClamd): T = send(clamd.connector, ClamavClient.DEFAULT_CONNECT_TIMEOUT)
