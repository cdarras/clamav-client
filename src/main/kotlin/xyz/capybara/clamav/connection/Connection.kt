package xyz.capybara.clamav.connection

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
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

/** Timeout for the socket API, in milliseconds: `0` means no timeout. */
internal fun Duration.toTimeoutMillis(): Int = when {
    isZero -> 0
    else -> toMillis().coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
}
