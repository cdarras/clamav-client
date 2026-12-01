package xyz.capybara.clamav.commands.scan

import xyz.capybara.clamav.CommunicationException
import xyz.capybara.clamav.InvalidOptionValueException
import xyz.capybara.clamav.commands.scan.result.ScanResult
import xyz.capybara.clamav.commands.withConnection
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

internal class InStream(private val inputStream: InputStream,
                        chunkSize : Int = DEFAULT_CHUNK_SIZE) : ScanCommand() {

    override val commandString
        get() = "INSTREAM"

    override val format
        get() = CommandFormat.NULL_CHAR

    private val chunkSize = chunkSize.takeIf { it > 0 }
        ?: throw InvalidOptionValueException(commandString, "chunkSize", "must be greater than 0")

    override fun send(server: InetSocketAddress, timeoutMillis: Int): ScanResult {
        try {
            return withConnection(server, timeoutMillis) { socket ->
                try {
                    sendStream(socket)
                } catch (writeFailure: IOException) {
                    // The daemon may have stopped reading and closed the connection after sending an error,
                    // e.g. "INSTREAM size limit exceeded. ERROR": report that error rather than the broken connection
                    val response = readResponseAfterWriteFailure(socket) ?: throw writeFailure
                    return@withConnection processResponse(response)
                }
                readResponse(socket.getInputStream())
            }
        } catch (e: IOException) {
            throw CommunicationException(e)
        }
    }

    @Throws(IOException::class)
    private fun sendStream(socket: Socket) {
        // DataOutputStream writes integers in big-endian order (== network byte order)
        // and, unlike SocketChannel.write(), always writes the whole content
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), chunkSize + 4))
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
     * Best effort: depending on the platform, the response may be lost when the daemon resets the connection.
     */
    private fun readResponseAfterWriteFailure(socket: Socket): ByteArray? = try {
        socket.soTimeout = AFTER_WRITE_FAILURE_READ_TIMEOUT_MILLIS
        socket.getInputStream().readBytes().takeIf { it.isNotEmpty() }
    } catch (e: IOException) {
        null
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 64 * 1024
        private const val AFTER_WRITE_FAILURE_READ_TIMEOUT_MILLIS = 2000
    }
}
