package xyz.capybara.clamav.connection

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.nio.file.Path
import java.time.Duration
import javax.net.SocketFactory

/**
 * A connection to the ClamAV daemon. Each command uses its own connection: the daemon closes it once the
 * response has been sent.
 */
internal interface Connection : Closeable {
    val input: InputStream
    val output: OutputStream

    /** Changes the read timeout, e.g. to read a last response after a failed write. [Duration.ZERO]: no timeout. */
    fun setReadTimeout(timeout: Duration)
}

/**
 * Opens connections to the ClamAV daemon.
 */
internal interface Connector {
    /**
     * @param connectTimeout maximum time to establish the connection, [Duration.ZERO]: no timeout
     */
    @Throws(IOException::class)
    fun connect(connectTimeout: Duration): Connection
}

/**
 * TCP connections, created by [socketFactory] (e.g. an `SSLSocketFactory` to go through a TLS proxy).
 *
 * The host name is resolved again on every connection, so that a daemon whose IP address changes
 * (container restart, failover...) is reached without having to recreate the client.
 *
 * A blocking [Socket] is used on purpose: its streams honor the read timeout and always write the whole content,
 * unlike `SocketChannel`.
 */
internal class TcpConnector(
    private val host: String,
    private val port: Int,
    private val readTimeout: Duration,
    private val socketFactory: SocketFactory,
) : Connector {

    override fun connect(connectTimeout: Duration): Connection {
        val socket = socketFactory.createSocket()
        try {
            socket.soTimeout = readTimeout.toTimeoutMillis()
            socket.connect(InetSocketAddress(host, port), connectTimeout.toTimeoutMillis())
            return SocketConnection(socket)
        } catch (e: IOException) {
            socket.close()
            throw e
        }
    }

    private class SocketConnection(private val socket: Socket) : Connection {
        override val input: InputStream = socket.getInputStream()
        override val output: OutputStream = socket.getOutputStream()

        override fun setReadTimeout(timeout: Duration) {
            socket.soTimeout = timeout.toTimeoutMillis()
        }

        override fun close() = socket.close()
    }
}

/**
 * Unix domain socket connections (clamd `LocalSocket` setting).
 *
 * `SO_TIMEOUT` is not available on Unix domain socket channels: the channel is used in non-blocking mode and
 * reads and writes wait with a [Selector], bounded by the read timeout. Connecting to a local socket does not
 * block, so the connect timeout does not apply.
 */
internal class UnixSocketConnector(
    private val path: Path,
    private val readTimeout: Duration,
) : Connector {

    override fun connect(connectTimeout: Duration): Connection {
        val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
        try {
            channel.connect(UnixDomainSocketAddress.of(path))
            return ChannelConnection(channel, readTimeout)
        } catch (e: IOException) {
            channel.close()
            throw e
        }
    }

    private class ChannelConnection(private val channel: SocketChannel, private var readTimeout: Duration) : Connection {
        private val selector: Selector = Selector.open()
        private val key: SelectionKey

        init {
            channel.configureBlocking(false)
            key = channel.register(selector, 0)
        }

        override val input: InputStream = object : InputStream() {
            override fun read(): Int {
                val byte = ByteArray(1)
                return if (read(byte, 0, 1) == -1) -1 else byte[0].toInt() and 0xFF
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val buffer = ByteBuffer.wrap(b, off, len)
                while (true) {
                    val count = channel.read(buffer)
                    if (count != 0) return count
                    await(SelectionKey.OP_READ)
                }
            }
        }

        override val output: OutputStream = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                // a non-blocking channel may write only part of the buffer: loop until everything is written
                val buffer = ByteBuffer.wrap(b, off, len)
                while (buffer.hasRemaining()) {
                    if (channel.write(buffer) == 0) await(SelectionKey.OP_WRITE)
                }
            }
        }

        /** Waits until the channel is ready for [operation], at most [readTimeout]. */
        private fun await(operation: Int) {
            key.interestOps(operation)
            val ready = selector.select(readTimeout.toTimeoutMillis().toLong())
            selector.selectedKeys().clear()
            if (ready == 0 && !readTimeout.isZero) {
                throw SocketTimeoutException("No data from the ClamAV daemon within $readTimeout")
            }
        }

        override fun setReadTimeout(timeout: Duration) {
            readTimeout = timeout
        }

        override fun close() {
            selector.close()
            channel.close()
        }
    }
}

/** Timeout for the socket API, in milliseconds: `0` means no timeout. */
internal fun Duration.toTimeoutMillis(): Int = when {
    isZero -> 0
    else -> toMillis().coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
}
