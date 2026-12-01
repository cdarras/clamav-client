package xyz.capybara.clamav

import xyz.capybara.clamav.commands.*
import xyz.capybara.clamav.commands.scan.ContScan
import xyz.capybara.clamav.commands.scan.InStream
import xyz.capybara.clamav.commands.scan.MultiScan
import xyz.capybara.clamav.commands.scan.Scan
import xyz.capybara.clamav.commands.scan.result.ScanResult
import xyz.capybara.clamav.commands.withConnection
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.file.Path
import java.time.Duration

/**
 * Kotlin ClamAV client. Create it with [builder]:
 *
 * ```java
 * ClamavClient client = ClamavClient.builder()
 *     .host("clamav").port(3310)
 *     .timeout(Duration.ofMinutes(5))
 *     .build();
 * ```
 *
 * @constructor
 * Creates a ClamavClient which will connect to the ClamAV daemon on the given socket address running on the given platform.
 * Deprecated: use [builder], the constructors are removed in 3.0.0.
 *
 * @property server         Server socket address (IP address and port or hostname and port)
 * @property serverPlatform Server platform (determines the file path separator to use when launching a file/directory scan on the server filesystem)
 * @property timeoutMillis  Timeout in milliseconds applied to the connection and to every read of every command.
 *                          `0` (the default) means no timeout. When using a timeout, choose a value long enough
 *                          for the ClamAV daemon to scan your largest files.
 */
open class ClamavClient
@Deprecated("Use ClamavClient.builder(): the constructors are removed in 3.0.0",
    ReplaceWith("ClamavClient.builder().address(server).serverPlatform(serverPlatform).timeout(Duration.ofMillis(timeoutMillis.toLong())).build()", "java.time.Duration"))
@JvmOverloads
constructor(val server: InetSocketAddress,
            val serverPlatform: Platform = DEFAULT_SERVER_PLATFORM,
            val timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS
) {
    init {
        require(timeoutMillis >= 0) { "timeoutMillis must be greater than or equal to 0" }
    }

    /**
     * Creates a ClamavClient which will connect to the ClamAV daemon on the given hostname running on the given platform.
     *
     * Default values:
     *  Port: 3310
     *
     * @param serverHostname Server hostname
     * @param serverPlatform Server platform (determines the file path separator to use when launching a file/directory scan on the server filesystem)
     */
    @Deprecated("Use ClamavClient.builder(): the constructors are removed in 3.0.0",
        ReplaceWith("ClamavClient.builder().host(serverHostname).serverPlatform(serverPlatform).build()"))
    constructor(serverHostname: String, serverPlatform: Platform) : this(serverHostname, DEFAULT_SERVER_PORT, serverPlatform)

    /**
     * Creates a ClamavClient which will connect to the ClamAV daemon on the given hostname and port running on the given platform.
     *
     * @param serverHostname Server hostname
     * @param serverPort     Server port
     * @param serverPlatform Server platform (determines the file path separator to use when launching a file/directory scan on the server filesystem)
     * @param timeoutMillis  Timeout in milliseconds applied to the connection and to every read (`0`: no timeout)
     */
    @Deprecated("Use ClamavClient.builder(): the constructors are removed in 3.0.0",
        ReplaceWith("ClamavClient.builder().host(serverHostname).port(serverPort).serverPlatform(serverPlatform).timeout(Duration.ofMillis(timeoutMillis.toLong())).build()", "java.time.Duration"))
    @JvmOverloads constructor(serverHostname: String,
                              serverPort: Int = DEFAULT_SERVER_PORT,
                              serverPlatform: Platform = DEFAULT_SERVER_PLATFORM,
                              timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS) : this(InetSocketAddress(serverHostname, serverPort), serverPlatform, timeoutMillis)

    /** Size in bytes of the chunks used by [scan] when no chunk size is given (default: 64 KiB). */
    var chunkSize: Int = InStream.DEFAULT_CHUNK_SIZE
        private set

    private val availableCommands: Collection<String> by lazy { VersionCommands.send(server, timeoutMillis) }

    /**
     * Pings the ClamAV daemon. If a correct response has been received, the method simply returns.
     * Otherwise, a [ClamavException] is thrown.
     *
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    fun ping() = sendCommand(Ping)

    /**
     * Requests the version of the ClamAV daemon
     *
     * @return version of the ClamAV daemon
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    fun version(): String = sendCommand(Version)

    /**
     * Requests stats from the ClamAV daemon
     *
     * @return multilined String holding various stats given by the ClamAV daemon
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    fun stats(): String = sendCommand(Stats)

    /**
     * Triggers the virus databases reloading by the ClamAV daemon
     *
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    fun reloadVirusDatabases() = sendCommand(Reload)

    /**
     * Immediately shutdowns the ClamAV daemon
     *
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    fun shutdownServer() = sendCommand(Shutdown)

    /**
     * Scans an `InputStream` and sends a response as soon as a virus has been found.
     *
     * @param inputStream inputStream to scan
     * @param chunkSize chunk size in bytes to use when sending the data to ClamAV (default: the [chunkSize] of the client)
     * @return result of the scan
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    @JvmOverloads fun scan(inputStream: InputStream, chunkSize: Int = this.chunkSize): ScanResult = sendCommand(InStream(inputStream, chunkSize))

    /**
     * Scans a file/directory on the filesystem of the ClamAV daemon and may continue the scan to the end
     * even if a virus has been found, depending on the `continueScan` argument.
     *
     * @param path         absolute path to the file/directory on the filesystem of the ClamAV daemon
     * @param continueScan continue the scan to the end even if a virus has been found
     * @return result of the scan
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    @JvmOverloads fun scan(path: Path, continueScan: Boolean = false): ScanResult =
            sendCommand(if (continueScan) ContScan(serverPlatform.toServerPath(path)) else Scan(serverPlatform.toServerPath(path)))

    /**
     * Scans a file/directory on the filesystem of the ClamAV daemon and will continue the scan to the end
     * even if a virus has been found.
     * This method may improve performances on SMP systems by performing a multi-threaded scan.
     *
     * @param path absolute path to the file/directory on the filesystem of the ClamAV daemon
     * @return result of the scan
     * @throws ClamavException Exception holding the real cause of malfunction
     */
    @Throws(ClamavException::class)
    fun parallelScan(path: Path): ScanResult = sendCommand(MultiScan(serverPlatform.toServerPath(path)))

    /**
     * Tries to connect to the ClamAV daemon until timeout expires.
     *
     * @param timeout the timeout value to be used in milliseconds. (default: 3000ms)
     * @return true if the ClamAV daemon could be reached before the timeout expires, false otherwise.
     */
    @JvmOverloads fun isReachable(timeout: Int = 3000) : Boolean {
        return try {
            // perform an independent socket connection with a connection timeout.
            withConnection(server, timeout) { true }
        } catch (e: IOException) {
            false
        }
    }

    @Throws(ClamavException::class)
    private fun <T> sendCommand(command: Command<T>): T {
        try {
            if (command.commandString in availableCommands) {
                return command.send(server, timeoutMillis)
            }
            throw UnsupportedCommandException(command.commandString)
        } catch (cause: RuntimeException) {
            throw ClamavException(cause)
        }
    }

    /**
     * Builder of [ClamavClient]. Every setting has a default value: `ClamavClient.builder().build()` connects
     * to `localhost:3310`.
     *
     * The constructors are removed in 3.0.0, whose builder has the same methods except [timeout],
     * replaced by separate `connectTimeout` and `readTimeout` settings.
     */
    class Builder internal constructor() {
        private var host: String = "localhost"
        private var port: Int = DEFAULT_SERVER_PORT
        private var serverPlatform: Platform = DEFAULT_SERVER_PLATFORM
        private var timeout: Duration = Duration.ZERO
        private var chunkSize: Int = InStream.DEFAULT_CHUNK_SIZE

        /** Host name or IP address of the daemon (default: `localhost`). Resolved again on every connection. */
        fun host(host: String) = apply {
            require(host.isNotBlank()) { "host must not be blank" }
            this.host = host
        }

        /** TCP port of the daemon (default: [DEFAULT_SERVER_PORT]). */
        fun port(port: Int) = apply {
            require(port in 1..65535) { "port must be between 1 and 65535: $port" }
            this.port = port
        }

        /** Host and port of the daemon. */
        fun address(address: InetSocketAddress) = host(address.hostString).port(address.port)

        /**
         * Platform of the daemon, which determines the path separator of server-side paths
         * (default: [Platform.JVM_PLATFORM], the platform of this JVM).
         */
        fun serverPlatform(serverPlatform: Platform) = apply { this.serverPlatform = serverPlatform }

        /**
         * Timeout applied to the connection and to every read of every command (default: no timeout).
         * It must be long enough for the daemon to scan the largest contents. [Duration.ZERO]: no timeout.
         * In 3.0.0, it is replaced by separate `connectTimeout` and `readTimeout` settings.
         */
        fun timeout(timeout: Duration) = apply {
            require(!timeout.isNegative) { "timeout must not be negative: $timeout" }
            require(timeout.toMillis() <= Int.MAX_VALUE) { "timeout must not exceed ${Int.MAX_VALUE} ms: $timeout" }
            this.timeout = timeout
        }

        /** Size in bytes of the chunks used to send contents to scan (default: 64 KiB). */
        fun chunkSize(chunkSize: Int) = apply {
            require(chunkSize > 0) { "chunkSize must be greater than 0: $chunkSize" }
            this.chunkSize = chunkSize
        }

        @Suppress("DEPRECATION")
        fun build(): ClamavClient {
            // a timeout shorter than 1 ms would mean "no timeout" for the socket API
            val timeoutMillis = if (timeout.isZero) 0 else timeout.toMillis().coerceAtLeast(1).toInt()
            return ClamavClient(InetSocketAddress.createUnresolved(host, port), serverPlatform, timeoutMillis)
                .also { it.chunkSize = chunkSize }
        }
    }

    companion object {
        @JvmStatic
        fun builder(): Builder = Builder()

        const val DEFAULT_SERVER_PORT = 3310
        /** Default timeout: none, i.e. the behavior of versions <= 2.1.2. */
        const val DEFAULT_TIMEOUT_MILLIS = 0
        @JvmField
        val DEFAULT_SERVER_PLATFORM = Platform.JVM_PLATFORM
    }
}

/**
 * This enum is used to determine the file separator char which will be used when building the path
 * to the file/directory to scan on the server filesystem. The possible values are:
 *
 *  * UNIX: the file separator will be `/`
 *  * WINDOWS: the file separator will be `\`
 *  * JVM_PLATFORM: the file separator will be the same as the one of the platform the JVM is running on
 *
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
