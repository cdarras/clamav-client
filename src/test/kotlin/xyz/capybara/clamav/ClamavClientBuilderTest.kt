package xyz.capybara.clamav

import org.assertj.core.api.Assertions.assertThatIllegalArgumentException
import org.assertj.core.api.BDDAssertions.then
import org.junit.jupiter.api.Test
import xyz.capybara.clamav.commands.scan.result.ScanResult
import java.net.InetSocketAddress
import java.time.Duration

class ClamavClientBuilderTest {

    @Test
    fun `should create a client with default settings`() {
        val client = ClamavClient.builder().build()

        then(client.server.hostString).isEqualTo("localhost")
        then(client.server.port).isEqualTo(ClamavClient.DEFAULT_SERVER_PORT)
        then(client.serverPlatform).isEqualTo(Platform.JVM_PLATFORM)
        then(client.timeoutMillis).isEqualTo(0)
        then(client.chunkSize).isEqualTo(64 * 1024)
    }

    @Test
    fun `should create a client with custom settings`() {
        val client = ClamavClient.builder()
            .host("clamav.example")
            .port(3311)
            .serverPlatform(Platform.UNIX)
            .timeout(Duration.ofSeconds(30))
            .chunkSize(8192)
            .build()

        then(client.server.hostString).isEqualTo("clamav.example")
        then(client.server.port).isEqualTo(3311)
        then(client.serverPlatform).isEqualTo(Platform.UNIX)
        then(client.timeoutMillis).isEqualTo(30_000)
        then(client.chunkSize).isEqualTo(8192)
    }

    @Test
    fun `should create a client for a socket address`() {
        val client = ClamavClient.builder().address(InetSocketAddress("clamav.example", 3311)).build()

        then(client.server.hostString).isEqualTo("clamav.example")
        then(client.server.port).isEqualTo(3311)
    }

    @Test
    fun `should not turn a sub-millisecond timeout into no timeout`() {
        then(ClamavClient.builder().timeout(Duration.ofNanos(1)).build().timeoutMillis).isEqualTo(1)
    }

    @Test
    fun `should reject invalid settings`() {
        val builder = ClamavClient.builder()

        assertThatIllegalArgumentException().isThrownBy { builder.host(" ") }
        assertThatIllegalArgumentException().isThrownBy { builder.port(0) }
        assertThatIllegalArgumentException().isThrownBy { builder.port(65536) }
        assertThatIllegalArgumentException().isThrownBy { builder.timeout(Duration.ofSeconds(-1)) }
        assertThatIllegalArgumentException().isThrownBy { builder.timeout(Duration.ofDays(30)) }
        assertThatIllegalArgumentException().isThrownBy { builder.chunkSize(0) }
    }

    @Test
    fun `should communicate with the ClamAV daemon using the chunk size of the client`() {
        FakeClamd().use { clamd ->
            val client = ClamavClient.builder().address(clamd.address).chunkSize(4).build()

            client.ping()
            then(client.scan("0123456789".byteInputStream())).isEqualTo(ScanResult.OK)

            then(clamd.requests.single { it.command == "INSTREAM" }.chunks.map { it.size }).containsExactly(4, 4, 2)
        }
    }
}
