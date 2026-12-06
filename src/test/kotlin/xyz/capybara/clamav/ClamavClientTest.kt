package xyz.capybara.clamav

import org.assertj.core.api.Assertions.assertThatExceptionOfType
import org.assertj.core.api.Assertions.assertThatIllegalArgumentException
import org.assertj.core.api.BDDAssertions.then
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import xyz.capybara.clamav.commands.scan.result.ScanResult
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.Paths
import java.time.Duration

class ClamavClientTest {

    @Test
    fun `should create a client with default settings`() {
        val client = ClamavClient.builder().build()

        then(client.host).isEqualTo("localhost")
        then(client.port).isEqualTo(ClamavClient.DEFAULT_SERVER_PORT)
        then(client.serverPlatform).isEqualTo(Platform.JVM_PLATFORM)
        then(client.connectTimeout).isEqualTo(Duration.ofSeconds(10))
        then(client.readTimeout).isEqualTo(Duration.ZERO)
        then(client.chunkSize).isEqualTo(64 * 1024)
    }

    @Test
    fun `should create a client with custom settings`() {
        val client = ClamavClient.builder()
            .host("clamav.example")
            .port(3311)
            .serverPlatform(Platform.UNIX)
            .connectTimeout(Duration.ofSeconds(2))
            .readTimeout(Duration.ofMinutes(5))
            .chunkSize(8192)
            .build()

        then(client.host).isEqualTo("clamav.example")
        then(client.port).isEqualTo(3311)
        then(client.serverPlatform).isEqualTo(Platform.UNIX)
        then(client.connectTimeout).isEqualTo(Duration.ofSeconds(2))
        then(client.readTimeout).isEqualTo(Duration.ofMinutes(5))
        then(client.chunkSize).isEqualTo(8192)
    }

    @Test
    fun `should create a client for a socket address`() {
        val client = ClamavClient.builder().address(InetSocketAddress("clamav.example", 3311)).build()

        then(client.host).isEqualTo("clamav.example")
        then(client.port).isEqualTo(3311)
    }

    @Test
    fun `should use the last transport set on the builder`() {
        val socket = Paths.get("/var/run/clamav/clamd.ctl")

        then(ClamavClient.builder().unixSocket(socket).build().unixSocket).isEqualTo(socket)
        then(ClamavClient.builder().unixSocket(socket).host("clamav").build().unixSocket).isNull()
        then(ClamavClient.builder().host("clamav").unixSocket(socket).build().unixSocket).isEqualTo(socket)
    }

    @Test
    fun `should reject invalid settings`() {
        val builder = ClamavClient.builder()

        assertThatIllegalArgumentException().isThrownBy { builder.host(" ") }
        assertThatIllegalArgumentException().isThrownBy { builder.port(0) }
        assertThatIllegalArgumentException().isThrownBy { builder.port(65536) }
        assertThatIllegalArgumentException().isThrownBy { builder.connectTimeout(Duration.ofSeconds(-1)) }
        assertThatIllegalArgumentException().isThrownBy { builder.readTimeout(Duration.ofSeconds(-1)) }
        assertThatIllegalArgumentException().isThrownBy { builder.chunkSize(0) }
    }

    @Test
    fun `should communicate with the ClamAV daemon`() {
        FakeClamd().use { clamd ->
            val client = clamd.clientBuilder().build()

            client.ping()
            then(client.version()).startsWith("ClamAV")
            then(client.scan("content".byteInputStream())).isEqualTo(ScanResult.OK)
        }
    }

    @Test
    fun `should scan local contents by sending them to the ClamAV daemon`() {
        FakeClamd().use { clamd ->
            val client = clamd.clientBuilder().build()
            val localFile = Files.createTempFile("clamav-client", ".txt")
            try {
                Files.write(localFile, "file content".toByteArray())

                then(client.scan(localFile)).isEqualTo(ScanResult.OK)
                then(client.scan("bytes content".toByteArray())).isEqualTo(ScanResult.OK)
            } finally {
                Files.delete(localFile)
            }

            then(clamd.requests.filter { it.command == "INSTREAM" }.map { String(it.streamContent) })
                .containsExactly("file content", "bytes content")
        }
    }

    @Test
    fun `should send server-side paths to the ClamAV daemon`() {
        FakeClamd { if (it.command.contains(' ')) "${it.command.substringAfter(' ')}: OK" else FakeClamd.defaultResponse(it) }
            .use { clamd ->
                val client = clamd.clientBuilder().serverPlatform(Platform.UNIX).build()

                client.scanServerPath(Paths.get("/data/a"))
                client.scanServerPath("/data/b", continueScan = true)
                client.parallelScanServerPath("/data/c")

                then(clamd.requests.map { it.command }.filter { it.contains(' ') })
                    .containsExactly("SCAN /data/a", "CONTSCAN /data/b", "MULTISCAN /data/c")
            }
    }

    @Test
    fun `should communicate with the ClamAV daemon through a Unix domain socket`() {
        FakeClamd(unixSocket = true).use { clamd ->
            val client = clamd.clientBuilder().build()

            client.ping()
            then(client.version()).startsWith("ClamAV")
            then(client.scan("content".byteInputStream())).isEqualTo(ScanResult.OK)
            then(client.isReachable()).isTrue
        }
    }

    @Test
    fun `should fail with a timeout when the ClamAV daemon does not respond on a Unix domain socket`() {
        FakeClamd(unixSocket = true) { null }.use { clamd ->
            val client = clamd.clientBuilder().readTimeout(Duration.ofMillis(300)).build()

            assertTimeoutPreemptively(Duration.ofSeconds(10)) {
                assertThatExceptionOfType(ClamavTimeoutException::class.java).isThrownBy { client.ping() }
            }
        }
    }

    @Test
    fun `should resolve the server host name when connecting`() {
        FakeClamd().use { clamd ->
            // The host name is only resolved when a command is sent, not when the client is created
            val client = ClamavClient.builder().address(InetSocketAddress.createUnresolved("localhost", clamd.port)).build()

            client.ping()
        }
    }

    @Test
    fun `should fail with a timeout when the ClamAV daemon does not respond`() {
        FakeClamd { null }.use { clamd ->
            val client = clamd.clientBuilder().readTimeout(Duration.ofMillis(300)).build()

            assertTimeoutPreemptively(Duration.ofSeconds(10)) {
                assertThatExceptionOfType(ClamavTimeoutException::class.java)
                    .isThrownBy { client.ping() }
                    .withRootCauseInstanceOf(SocketTimeoutException::class.java)
            }
        }
    }

    @Test
    fun `should fail with a communication error when the ClamAV daemon is not reachable`() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val client = ClamavClient.builder().host("localhost").port(closedPort).build()

        assertThatExceptionOfType(ClamavCommunicationException::class.java).isThrownBy { client.ping() }
    }

    @Test
    fun `should fail when the ClamAV daemon does not support a command`() {
        FakeClamd { if (it.command == "VERSIONCOMMANDS") "ClamAV 1.4.2| COMMANDS: PING VERSION" else null }.use { clamd ->
            assertThatExceptionOfType(UnsupportedCommandException::class.java)
                .isThrownBy { clamd.clientBuilder().build().stats() }
                .satisfies({ then(it.command).isEqualTo("STATS") })
        }
    }

    @Test
    fun `should tell whether the ClamAV daemon is reachable`() {
        FakeClamd().use { clamd ->
            then(clamd.clientBuilder().build().isReachable()).isTrue
        }
        val closedPort = ServerSocket(0).use { it.localPort }
        then(ClamavClient.builder().port(closedPort).build().isReachable(Duration.ofMillis(500))).isFalse
        then(ClamavClient.builder().host("unknown-host.invalid").build().isReachable(Duration.ofMillis(500))).isFalse
    }
}
