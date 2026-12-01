package xyz.capybara.clamav.commands

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import xyz.capybara.clamav.UnsupportedCommandException
import xyz.capybara.clamav.connection.Connector
import xyz.capybara.clamav.toClamavException
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.time.Duration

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

    /**
     * Sends the command on a new connection opened by [connector] and returns the parsed response.
     */
    open fun send(connector: Connector, connectTimeout: Duration): T {
        try {
            return connector.connect(connectTimeout).use { connection ->
                connection.output.apply {
                    write(rawCommand)
                    flush()
                }
                readResponse(connection.input)
            }
        } catch (e: IOException) {
            throw e.toClamavException()
        }
    }

    /** Reads the whole response: the ClamAV daemon closes the connection once the response has been sent. */
    @Throws(IOException::class)
    protected fun readResponse(inputStream: InputStream): T = processResponse(inputStream.readBytes())

    protected fun processResponse(response: ByteArray): T {
        val responseString = removeResponseTerminator(response.toString(StandardCharsets.UTF_8))
        if (responseString == "UNKNOWN COMMAND") {
            throw UnsupportedCommandException(commandString)
        }
        logger.debug("{} - Response: {}", commandString, responseString)
        return parseResponse(responseString)
    }

    private fun removeResponseTerminator(responseString: String) = responseString.substringBeforeLast(format.terminator)

    protected abstract fun parseResponse(responseString: String): T

    enum class CommandFormat(val prefix: Char, val terminator: Char) {
        NULL_CHAR('z', '\u0000'),
        NEW_LINE('n', '\n')
    }

    companion object {
        internal val logger: Logger = LoggerFactory.getLogger(Command::class.java)
    }
}
