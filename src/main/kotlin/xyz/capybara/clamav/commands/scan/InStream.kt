package xyz.capybara.clamav.commands.scan

import xyz.capybara.clamav.connection.Connection
import xyz.capybara.clamav.connection.Connector
import xyz.capybara.clamav.toClamavException
import xyz.capybara.clamav.commands.scan.result.ScanResult
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.Duration

internal class InStream(private val inputStream: InputStream, chunkSize: Int) : ScanCommand() {

    override val commandString
        get() = "INSTREAM"

    override val format
        get() = CommandFormat.NULL_CHAR

    private val chunkSize = chunkSize.also { require(it > 0) { "chunkSize must be greater than 0: $it" } }

    override fun send(connector: Connector, connectTimeout: Duration): ScanResult {
        try {
            return connector.connect(connectTimeout).use { connection ->
                try {
                    sendStream(connection)
                } catch (writeFailure: IOException) {
                    // The daemon may have stopped reading and closed the connection after sending an error,
                    // e.g. "INSTREAM size limit exceeded. ERROR": report that error rather than the broken connection
                    val response = readResponseAfterWriteFailure(connection) ?: throw writeFailure
                    return@use processResponse(response)
                }
                readResponse(connection.input)
            }
        } catch (e: IOException) {
            throw e.toClamavException()
        }
    }

    @Throws(IOException::class)
    private fun sendStream(connection: Connection) {
        // DataOutputStream writes integers in big-endian order (== network byte order)
        val output = DataOutputStream(BufferedOutputStream(connection.output, chunkSize + 4))
        output.write(rawCommand)

        val data = ByteArray(chunkSize)
        var readSize = inputStream.read(data)
        while (readSize != -1) {
            if (readSize > 0) {
                // The format of the chunk is: '<length><data>'
                output.writeInt(readSize)
                output.write(data, 0, readSize)
            }
            readSize = inputStream.read(data)
        }
        // Terminate the stream by sending a zero-length chunk
        output.writeInt(0)
        output.flush()
    }

    /**
     * Best effort: the response is lost when the platform discards received data on a reset connection (Windows).
     */
    private fun readResponseAfterWriteFailure(connection: Connection): ByteArray? = try {
        connection.setReadTimeout(AFTER_WRITE_FAILURE_READ_TIMEOUT)
        connection.input.readBytes().takeIf { it.isNotEmpty() }
    } catch (e: IOException) {
        null
    }

    companion object {
        private val AFTER_WRITE_FAILURE_READ_TIMEOUT: Duration = Duration.ofSeconds(2)
    }
}
