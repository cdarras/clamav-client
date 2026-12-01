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

                readResponse(socket.getInputStream())
            }
        } catch (e: IOException) {
            throw CommunicationException(e)
        }
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 2048
    }
}
