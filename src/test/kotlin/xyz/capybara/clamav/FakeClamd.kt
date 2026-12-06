package xyz.capybara.clamav

import xyz.capybara.clamav.commands.Command
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory
import kotlin.concurrent.thread
import xyz.capybara.clamav.connection.Connector
import xyz.capybara.clamav.connection.TcpConnector
import xyz.capybara.clamav.connection.UnixSocketConnector

/**
 * Minimal fake ClamAV daemon for unit tests, listening on the loopback interface or, with [unixSocket],
 * on a Unix domain socket created in a temporary directory.
 *
 * Each connection carries one command. The [respond] function returns the response to send back,
 * or `null` to simulate a hung daemon (no response until the client closes the connection).
 *
 * With a [maxStreamLength], an INSTREAM larger than this limit is answered like clamd does: the error is sent
 * and the connection is closed without reading the rest of the stream.
 */
class FakeClamd(
    private val maxStreamLength: Long? = null,
    unixSocket: Boolean = false,
    private val respond: (Request) -> String? = { FakeClamd.defaultResponse(it) }
) : AutoCloseable {

    class Request(val command: String, val chunks: List<ByteArray>) {
        val streamContent: ByteArray
            get() = chunks.fold(ByteArray(0)) { acc, chunk -> acc + chunk }
    }

    /** Path of the Unix domain socket, `null` for a TCP fake daemon. */
    // Created under target/: the default temporary directory may have a path that Unix domain sockets refuse
    // (Windows short names) or that is too long for them (108 characters on Linux)
    val socketPath: Path? = if (unixSocket) {
        Files.createDirectories(Paths.get("target"))
        Files.createTempDirectory(Paths.get("target"), "clamd").toAbsolutePath().resolve("clamd.sock")
    } else {
        null
    }

    // TCP: a plain ServerSocket, which closes connections like clamd (the response sent before closing a connection
    // with unread data still reaches the client). Unix domain sockets are only available through channels.
    private val serverSocket: ServerSocket? =
        if (socketPath == null) ServerSocket(0, 50, InetAddress.getLoopbackAddress()) else null

    private val serverChannel: ServerSocketChannel? = socketPath?.let {
        ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(it))
    }

    private val isOpen: Boolean
        get() = serverSocket?.isClosed == false || serverChannel?.isOpen == true

    private class AcceptedConnection(val input: InputStream, val output: OutputStream, val closeable: Closeable)

    private fun accept(): AcceptedConnection =
        serverSocket?.accept()?.let { AcceptedConnection(it.getInputStream(), it.getOutputStream(), it) }
            ?: serverChannel!!.accept().let { AcceptedConnection(Channels.newInputStream(it), Channels.newOutputStream(it), it) }

    val port: Int
        get() = checkNotNull(serverSocket) { "Unix domain socket fake daemon: no TCP port" }.localPort

    val address: InetSocketAddress
        get() = InetSocketAddress(InetAddress.getLoopbackAddress(), port)

    val requests: MutableList<Request> = CopyOnWriteArrayList()

    /** Builder of a client connected to this fake daemon. */
    fun clientBuilder(): ClamavClient.Builder =
        if (socketPath != null) ClamavClient.builder().unixSocket(socketPath) else ClamavClient.builder().address(address)

    internal val connector: Connector
        get() = if (socketPath != null) {
            UnixSocketConnector(socketPath, Duration.ZERO)
        } else {
            TcpConnector(address.hostString, port, Duration.ZERO, SocketFactory.getDefault())
        }

    init {
        thread(isDaemon = true, name = "fake-clamd-acceptor") {
            while (isOpen) {
                val connection = try {
                    accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true, name = "fake-clamd-connection") {
                    try {
                        connection.closeable.use { handle(connection.input, connection.output) }
                    } catch (e: IOException) {
                        // the client closed the connection early (e.g. timeout test): nothing to do
                    }
                }
            }
        }
    }

    private fun handle(inputStream: InputStream, output: OutputStream) {
        val input = DataInputStream(inputStream)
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
                    output.send("$SIZE_LIMIT_RESPONSE\u0000".toByteArray(StandardCharsets.UTF_8))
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
        output.send(response.toByteArray(StandardCharsets.UTF_8) + terminator.toByte())
    }

    private fun OutputStream.send(bytes: ByteArray) {
        write(bytes)
        flush()
    }

    override fun close() {
        serverSocket?.close()
        serverChannel?.close()
        socketPath?.let {
            Files.deleteIfExists(it)
            Files.deleteIfExists(it.parent)
        }
    }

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

/** Sends a command to the fake daemon through a real connection. */
internal fun <T> Command<T>.sendTo(clamd: FakeClamd): T = send(clamd.connector, ClamavClient.DEFAULT_CONNECT_TIMEOUT)
