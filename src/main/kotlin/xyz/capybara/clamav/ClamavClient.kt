package xyz.capybara.clamav

import xyz.capybara.clamav.commands.*
import xyz.capybara.clamav.commands.scan.AllMatchScan
import xyz.capybara.clamav.commands.scan.ContScan
import xyz.capybara.clamav.commands.scan.InStream
import xyz.capybara.clamav.commands.scan.MultiScan
import xyz.capybara.clamav.commands.scan.Scan
import xyz.capybara.clamav.commands.scan.result.ScanResult
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import javax.net.SocketFactory
import xyz.capybara.clamav.connection.Connector
import xyz.capybara.clamav.connection.TcpConnector
import xyz.capybara.clamav.connection.UnixSocketConnector

/**
 * Client of the ClamAV daemon (clamd). Create it with [builder]:
 *
 * ```java
 * ClamavClient client = ClamavClient.builder()
 *     .host("clamav").port(3310)
 *     .readTimeout(Duration.ofMinutes(5))
 *     .build();
 * ```
 *
 * The client is immutable and thread-safe: every command opens its own connection.
 */
class ClamavClient private constructor(builder: Builder) {

    /** Host name or IP address of the ClamAV daemon (not used with a [unixSocket]). */
    val host: String = builder.host

    /** TCP port of the ClamAV daemon (not used with a [unixSocket]). */
    val port: Int = builder.port

    /** Unix domain socket of the ClamAV daemon, `null` to connect over TCP to [host] and [port]. */
    val unixSocket: Path? = builder.unixSocket

    /** Platform of the ClamAV daemon: determines the path separator of server-side paths. */
    val serverPlatform: Platform = builder.serverPlatform

    /** Maximum time to connect to the daemon. [Duration.ZERO]: no timeout. */
    val connectTimeout: Duration = builder.connectTimeout

    /** Maximum time to wait for data from the daemon, e.g. a scan result. [Duration.ZERO]: no timeout. */
    val readTimeout: Duration = builder.readTimeout

    /** Size in bytes of the chunks used to send contents to scan. */
    val chunkSize: Int = builder.chunkSize

    private val connector: Connector = unixSocket?.let { UnixSocketConnector(it, readTimeout) }
        ?: TcpConnector(host, port, readTimeout, builder.socketFactory)

    private val availableCommands: Collection<String> by lazy { VersionCommands.send(connector, connectTimeout) }

    /**
     * Pings the ClamAV daemon. If a correct response has been received, the method simply returns.
     *
     * @throws ClamavException if the daemon cannot be reached or does not answer correctly
     */
    @Throws(ClamavException::class)
    fun ping() = sendCommand(Ping)

    /**
     * Requests the version of the ClamAV daemon.
     *
     * @return version of the ClamAV daemon
     * @throws ClamavException if the command fails
     */
    @Throws(ClamavException::class)
    fun version(): String = sendCommand(Version)

    /**
     * Requests stats from the ClamAV daemon.
     *
     * @return multi-line text holding various stats given by the ClamAV daemon
     * @throws ClamavException if the command fails
     */
    @Throws(ClamavException::class)
    fun stats(): String = sendCommand(Stats)

    /**
     * Triggers the virus databases reloading by the ClamAV daemon.
     *
     * @throws ClamavException if the command fails
     */
    @Throws(ClamavException::class)
    fun reloadVirusDatabases() = sendCommand(Reload)

    /**
     * Immediately shuts down the ClamAV daemon.
     *
     * @throws ClamavException if the command fails
     */
    @Throws(ClamavException::class)
    fun shutdownServer() = sendCommand(Shutdown)

    /**
     * Scans the content of an [InputStream], sent to the daemon in chunks of [chunkSize] bytes.
     * The daemon stops as soon as a virus has been found.
     *
     * @param inputStream content to scan, read until its end (not closed)
     * @return result of the scan
     * @throws StreamSizeLimitException if the content is larger than the `StreamMaxLength` of the daemon
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    fun scan(inputStream: InputStream): ScanResult = sendCommand(InStream(inputStream, chunkSize))

    /**
     * Scans a content, sent to the daemon in chunks of [chunkSize] bytes.
     *
     * @param content content to scan
     * @return result of the scan
     * @throws StreamSizeLimitException if the content is larger than the `StreamMaxLength` of the daemon
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    fun scan(content: ByteArray): ScanResult = scan(content.inputStream())

    /**
     * Scans a **local** file: its content is read by this client and sent to the daemon.
     * To scan a file located on the filesystem of the daemon, use [scanServerPath].
     *
     * @param file local file to scan
     * @return result of the scan
     * @throws IOException if the file cannot be read
     * @throws StreamSizeLimitException if the file is larger than the `StreamMaxLength` of the daemon
     * @throws ClamavException if the scan fails
     */
    @Throws(IOException::class, ClamavException::class)
    fun scan(file: Path): ScanResult = Files.newInputStream(file).use { scan(it) }

    /**
     * Scans a file/directory located **on the filesystem of the ClamAV daemon**, which reads it directly.
     * The path is converted with the [serverPlatform] separator.
     *
     * @param path         absolute path of the file/directory on the filesystem of the ClamAV daemon
     * @param continueScan `false` (default): stop at the first virus found; `true`: scan the whole directory
     * @return result of the scan
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    @JvmOverloads fun scanServerPath(path: Path, continueScan: Boolean = false): ScanResult =
        scanServerPath(serverPlatform.toServerPath(path), continueScan)

    /**
     * Scans a file/directory located **on the filesystem of the ClamAV daemon**, which reads it directly.
     *
     * @param path         absolute path of the file/directory on the filesystem of the ClamAV daemon, sent as is
     * @param continueScan `false` (default): stop at the first virus found; `true`: scan the whole directory
     * @return result of the scan
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    @JvmOverloads fun scanServerPath(path: String, continueScan: Boolean = false): ScanResult =
        sendCommand(if (continueScan) ContScan(path) else Scan(path))

    /**
     * Scans a file/directory located **on the filesystem of the ClamAV daemon** with several threads, and continues
     * to the end even if a virus has been found. The path is converted with the [serverPlatform] separator.
     *
     * @param path absolute path of the file/directory on the filesystem of the ClamAV daemon
     * @return result of the scan
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    fun parallelScanServerPath(path: Path): ScanResult = parallelScanServerPath(serverPlatform.toServerPath(path))

    /**
     * Scans a file/directory located **on the filesystem of the ClamAV daemon** with several threads, and continues
     * to the end even if a virus has been found.
     *
     * @param path absolute path of the file/directory on the filesystem of the ClamAV daemon, sent as is
     * @return result of the scan
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    fun parallelScanServerPath(path: String): ScanResult = sendCommand(MultiScan(path))

    /**
     * Scans a file/directory located **on the filesystem of the ClamAV daemon** and reports every signature
     * matching the infected file, instead of the first one. Like [scanServerPath] without `continueScan`, the scan
     * of a directory stops at the first infected file. The path is converted with the [serverPlatform] separator.
     *
     * @param path absolute path of the file/directory on the filesystem of the ClamAV daemon
     * @return result of the scan
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    fun allMatchScanServerPath(path: Path): ScanResult = allMatchScanServerPath(serverPlatform.toServerPath(path))

    /**
     * Scans a file/directory located **on the filesystem of the ClamAV daemon** and reports every signature
     * matching the infected file, instead of the first one. Like [scanServerPath] without `continueScan`, the scan
     * of a directory stops at the first infected file.
     *
     * @param path absolute path of the file/directory on the filesystem of the ClamAV daemon, sent as is
     * @return result of the scan
     * @throws ClamavException if the scan fails
     */
    @Throws(ClamavException::class)
    fun allMatchScanServerPath(path: String): ScanResult = sendCommand(AllMatchScan(path))

    /**
     * Tries to connect to the ClamAV daemon.
     *
     * @param timeout maximum time to connect (default: 3 seconds)
     * @return true if the ClamAV daemon could be reached before the timeout expires, false otherwise
     */
    @JvmOverloads fun isReachable(timeout: Duration = Duration.ofSeconds(3)): Boolean = try {
        connector.connect(timeout).close()
        true
    } catch (e: IOException) {
        false
    }

    @Throws(ClamavException::class)
    private fun <T> sendCommand(command: Command<T>): T {
        if (command.commandString !in availableCommands) {
            throw UnsupportedCommandException(command.commandString)
        }
        return command.send(connector, connectTimeout)
    }

    /**
     * Builder of [ClamavClient]. Every setting has a default value: `ClamavClient.builder().build()` connects
     * to `localhost:3310`.
     */
    class Builder internal constructor() {
        internal var host: String = "localhost"
            private set
        internal var port: Int = DEFAULT_SERVER_PORT
            private set
        internal var unixSocket: Path? = null
            private set
        internal var serverPlatform: Platform = Platform.JVM_PLATFORM
            private set
        internal var connectTimeout: Duration = DEFAULT_CONNECT_TIMEOUT
            private set
        internal var readTimeout: Duration = Duration.ZERO
            private set
        internal var chunkSize: Int = DEFAULT_CHUNK_SIZE
            private set
        internal var socketFactory: SocketFactory = SocketFactory.getDefault()
            private set

        /**
         * Host name or IP address of the daemon (default: `localhost`). Resolved again on every connection.
         * Connects over TCP instead of a previously set [unixSocket].
         */
        fun host(host: String) = apply {
            require(host.isNotBlank()) { "host must not be blank" }
            this.host = host
            this.unixSocket = null
        }

        /** TCP port of the daemon (default: [DEFAULT_SERVER_PORT]). */
        fun port(port: Int) = apply {
            require(port in 1..65535) { "port must be between 1 and 65535: $port" }
            this.port = port
            this.unixSocket = null
        }

        /**
         * Unix domain socket of the daemon (clamd `LocalSocket` setting), e.g. `/var/run/clamav/clamd.ctl`,
         * instead of TCP. The connect timeout and the socket factory do not apply to Unix domain sockets.
         */
        fun unixSocket(path: Path) = apply { this.unixSocket = path }

        /** Host and port of the daemon. */
        fun address(address: InetSocketAddress) = host(address.hostString).port(address.port)

        /**
         * Platform of the daemon, which determines the path separator of server-side paths
         * (default: [Platform.JVM_PLATFORM], the platform of this JVM).
         */
        fun serverPlatform(serverPlatform: Platform) = apply { this.serverPlatform = serverPlatform }

        /** Maximum time to connect to the daemon (default: 10 seconds). [Duration.ZERO]: no timeout. */
        fun connectTimeout(connectTimeout: Duration) = apply {
            require(!connectTimeout.isNegative) { "connectTimeout must not be negative: $connectTimeout" }
            this.connectTimeout = connectTimeout
        }

        /**
         * Maximum time to wait for data from the daemon (default: no timeout). It must be long enough for the daemon
         * to scan the largest contents. [Duration.ZERO]: no timeout.
         */
        fun readTimeout(readTimeout: Duration) = apply {
            require(!readTimeout.isNegative) { "readTimeout must not be negative: $readTimeout" }
            this.readTimeout = readTimeout
        }

        /** Size in bytes of the chunks used to send contents to scan (default: 64 KiB). */
        fun chunkSize(chunkSize: Int) = apply {
            require(chunkSize > 0) { "chunkSize must be greater than 0: $chunkSize" }
            this.chunkSize = chunkSize
        }

        /**
         * Factory of the TCP sockets (default: [SocketFactory.getDefault]). For instance, an `SSLSocketFactory`
         * reaches the daemon through a TLS proxy such as stunnel.
         */
        fun socketFactory(socketFactory: SocketFactory) = apply { this.socketFactory = socketFactory }

        fun build(): ClamavClient = ClamavClient(this)
    }

    companion object {
        /** Default TCP port of the ClamAV daemon. */
        const val DEFAULT_SERVER_PORT = 3310

        /** Default size of the chunks used to send contents to scan: 64 KiB. */
        const val DEFAULT_CHUNK_SIZE = 64 * 1024

        /** Default maximum time to connect to the daemon. */
        @JvmField
        val DEFAULT_CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)

        @JvmStatic
        fun builder(): Builder = Builder()
    }
}

/**
 * Determines the file separator used to build the path of a file/directory to scan on the server filesystem:
 *
 *  * UNIX: `/`
 *  * WINDOWS: `\`
 *  * JVM_PLATFORM: the separator of the platform this JVM is running on
 */
enum class Platform(private val separator: Char) {
    UNIX('/') {
        override fun toServerPath(path: Path): String = path.toString().replace(WINDOWS.separator, UNIX.separator)
    },
    WINDOWS('\\') {
        override fun toServerPath(path: Path): String = path.toString().replace(UNIX.separator, WINDOWS.separator)
    },
    JVM_PLATFORM(File.separatorChar) {
        override fun toServerPath(path: Path): String = path.toString()
    };

    abstract fun toServerPath(path: Path): String
}
