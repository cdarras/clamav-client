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
import java.time.Duration

class ClamavClientTest {

    @Test
    fun `should create a ClamavClient for the given hostname`() {
        // Given
        val hostname = "localhost"
        // When
        val client = ClamavClient(hostname)
        // Then
        then(client.server).isEqualTo(InetSocketAddress(hostname, ClamavClient.DEFAULT_SERVER_PORT))
        then(client.serverPlatform).isEqualTo(ClamavClient.DEFAULT_SERVER_PLATFORM)
    }

    @Test
    fun `should create a ClamavClient for the given hostname and port`() {
        // Given
        val hostname = "localhost"
        val port = 3311
        // When
        val client = ClamavClient(hostname, port)
        // Then
        then(client.server).isEqualTo(InetSocketAddress(hostname, port))
        then(client.serverPlatform).isEqualTo(ClamavClient.DEFAULT_SERVER_PLATFORM)
    }

    @Test
    fun `should create a ClamavClient for the given hostname and platform`() {
        // Given
        val hostname = "localhost"
        val platform = Platform.UNIX
        // When
        val client = ClamavClient(hostname, platform)
        // Then
        then(client.server).isEqualTo(InetSocketAddress(hostname, ClamavClient.DEFAULT_SERVER_PORT))
        then(client.serverPlatform).isEqualTo(platform)
    }

    @Test
    fun `should create a ClamavClient for the hostname, port and platform`() {
        // Given
        val hostname = "localhost"
        val port = 3311
        val platform = Platform.UNIX
        // When
        val client = ClamavClient(hostname, port, platform)
        // Then
        then(client.server).isEqualTo(InetSocketAddress(hostname, port))
        then(client.serverPlatform).isEqualTo(platform)
    }

    @Test
    fun `should create a ClamavClient for the given socket address`() {
        // Given
        val socketAddress = InetSocketAddress("localhost", 3311)
        // When
        val client = ClamavClient(socketAddress)
        // Then
        then(client.server).isEqualTo(socketAddress)
        then(client.serverPlatform).isEqualTo(ClamavClient.DEFAULT_SERVER_PLATFORM)
    }

    @Test
    fun `should create a ClamavClient for the given socket address and platform`() {
        // Given
        val socketAddress = InetSocketAddress("localhost", 3311)
        val platform = Platform.UNIX
        // When
        val client = ClamavClient(socketAddress, platform)
        // Then
        then(client.server).isEqualTo(socketAddress)
        then(client.serverPlatform).isEqualTo(platform)
    }

    @Test
    fun `should create a ClamavClient without timeout by default`() {
        then(ClamavClient("localhost").timeoutMillis).isEqualTo(0)
        then(ClamavClient(InetSocketAddress("localhost", 3311)).timeoutMillis).isEqualTo(0)
    }

    @Test
    fun `should create a ClamavClient with a timeout`() {
        // When
        val client = ClamavClient("localhost", 3311, Platform.UNIX, 500)
        // Then
        then(client.server).isEqualTo(InetSocketAddress("localhost", 3311))
        then(client.serverPlatform).isEqualTo(Platform.UNIX)
        then(client.timeoutMillis).isEqualTo(500)
    }

    @Test
    fun `should reject a negative timeout`() {
        assertThatIllegalArgumentException().isThrownBy { ClamavClient("localhost", 3311, Platform.UNIX, -1) }
    }

    @Test
    fun `should communicate with the ClamAV daemon`() {
        FakeClamd().use { clamd ->
            val client = ClamavClient(clamd.address)

            client.ping()
            then(client.version()).startsWith("ClamAV")
            then(client.scan("content".byteInputStream())).isEqualTo(ScanResult.OK)
        }
    }

    @Test
    fun `should resolve the server host name when connecting rather than when creating the client`() {
        FakeClamd().use { clamd ->
            // An unresolved address could not be used before: the host name was only resolved at creation
            val client = ClamavClient(InetSocketAddress.createUnresolved("localhost", clamd.port))

            client.ping()
        }
    }

    @Test
    fun `should fail with a timeout when the ClamAV daemon does not respond`() {
        FakeClamd { null }.use { clamd ->
            val client = ClamavClient(clamd.address, timeoutMillis = 300)

            assertTimeoutPreemptively(Duration.ofSeconds(10)) {
                assertThatExceptionOfType(ClamavTimeoutException::class.java)
                    .isThrownBy { client.ping() }
                    .havingRootCause()
                    .isInstanceOf(SocketTimeoutException::class.java)
            }
        }
    }

    @Test
    fun `should tell whether the ClamAV daemon is reachable`() {
        FakeClamd().use { clamd ->
            then(ClamavClient(clamd.address).isReachable()).isTrue
        }
        val closedPort = ServerSocket(0).use { it.localPort }
        then(ClamavClient("localhost", closedPort).isReachable(500)).isFalse
        then(ClamavClient("unknown-host.invalid").isReachable(500)).isFalse
    }
}
