package xyz.capybara.clamav.commands

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import xyz.capybara.clamav.ClamavException
import xyz.capybara.clamav.CommunicationException
import xyz.capybara.clamav.UnknownCommandException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

/** No timeout: connect and read block indefinitely (behavior of versions <= 2.1.2). */
internal const val NO_TIMEOUT = 0

/**
 * Opens a new connection to [server] and passes the connected socket to [block].
 *
 * - The host name of [server] is resolved again on every connection, so that a ClamAV daemon whose IP address
 *   changes (container restart, failover...) is reached without having to recreate the client.
 * - [timeoutMillis] bounds both the connection and every read on the socket. [NO_TIMEOUT] means no timeout.
 *
 * A plain blocking [Socket] is used on purpose: `SocketChannel.read()` ignores `SO_TIMEOUT` and
 * `SocketChannel.write()` may write only part of a buffer, whereas the socket streams honor the timeout
 * and always write the whole content.
 */
internal fun <R> withConnection(server: InetSocketAddress, timeoutMillis: Int, block: (Socket) -> R): R {
    val address = InetSocketAddress(server.hostString, server.port)
    return Socket().use { socket ->
        socket.soTimeout = timeoutMillis
        socket.connect(address, timeoutMillis)
        block(socket)
    }
}

internal abstract class Command<out T> {
    abstract val commandString: String

    protected abstract val format: CommandFormat

    /** Optional argument appended to the command, separated by a space. */
    protected open val commandArgument: String?
        get() = null

    protected val rawCommand: ByteArray
        get() {
            val argument = commandArgument?.let { " $it" } ?: ""
            return "${format.prefix}$commandString$argument${format.terminator}".toByteArray(StandardCharsets.UTF_8)
        }

    open fun send(server: InetSocketAddress, timeoutMillis: Int = NO_TIMEOUT): T {
        try {
            return withConnection(server, timeoutMillis) { socket ->
                socket.getOutputStream().apply {
                    write(rawCommand)
                    flush()
                }
                readResponse(socket.getInputStream())
            }
        } catch (e: IOException) {
            throw CommunicationException(e)
        }
    }

    /** Reads the whole response: the ClamAV daemon closes the connection once the response has been sent. */
    @Throws(IOException::class)
    protected fun readResponse(inputStream: InputStream): T = processResponse(inputStream.readBytes())

    protected fun processResponse(response: ByteArray): T {
        val responseString = removeResponseTerminator(response.toString(StandardCharsets.UTF_8))
        if (responseString == "UNKNOWN COMMAND") {
            throw UnknownCommandException(commandString)
        }
        logger.debug("{} - Response: {}", commandString, responseString)
        return parseResponse(responseString)
    }

    private fun removeResponseTerminator(responseString: String) = responseString.substringBeforeLast(format.terminator)

    protected abstract fun parseResponse(responseString: String): T

    enum class CommandFormat(val prefix: Char, val terminator: Char) {
        NULL_CHAR('z', '\u0000'),
        NEW_LINE('n', '\n');

        companion object {
            fun fromPrefix(prefix: Char): CommandFormat = when(prefix) {
                'z' -> NULL_CHAR
                'n' -> NEW_LINE
                else -> throw ClamavException(IllegalArgumentException(prefix.toString()))
            }
        }
    }

    companion object {
        internal val logger: Logger = LoggerFactory.getLogger(Command::class.java)
    }
}
