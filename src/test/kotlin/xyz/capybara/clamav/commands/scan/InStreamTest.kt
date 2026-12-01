package xyz.capybara.clamav.commands.scan

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatExceptionOfType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.EnabledForJreRange
import org.junit.jupiter.api.condition.JRE
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import xyz.capybara.clamav.ClamavClient
import xyz.capybara.clamav.FakeClamd
import xyz.capybara.clamav.sendTo
import xyz.capybara.clamav.StreamSizeLimitException
import xyz.capybara.clamav.commands.scan.result.ScanResult
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.random.Random

class InStreamTest {

    private val fakeClamd = FakeClamd()

    @AfterEach
    fun tearDown() = fakeClamd.close()

    @ParameterizedTest
    @ValueSource(ints = [1, 7, 4096, 10000])
    fun `should send the stream in chunks of the configured size`(chunkSize: Int) {
        // Given
        val content = Random(42).nextBytes(10_000)

        // When
        val result = InStream(ByteArrayInputStream(content), chunkSize).sendTo(fakeClamd)

        // Then
        assertThat(result).isEqualTo(ScanResult.OK)
        val request = fakeClamd.requests.single()
        assertThat(request.command).isEqualTo("INSTREAM")
        assertThat(request.chunks.dropLast(1)).allSatisfy { assertThat(it).hasSize(chunkSize) }
        assertThat(request.chunks.last().size).isEqualTo(10_000 - (request.chunks.size - 1) * chunkSize)
        assertThat(request.streamContent).isEqualTo(content)
    }

    @Test
    fun `should use the default chunkSize when chunkSize is not configured`() {
        // Given
        val content = ByteArray(ClamavClient.DEFAULT_CHUNK_SIZE * 2 + 1)

        // When
        InStream(ByteArrayInputStream(content), ClamavClient.DEFAULT_CHUNK_SIZE).sendTo(fakeClamd)

        // Then
        assertThat(fakeClamd.requests.single().chunks.map { it.size })
            .containsExactly(ClamavClient.DEFAULT_CHUNK_SIZE, ClamavClient.DEFAULT_CHUNK_SIZE, 1)
    }

    @Test
    fun `should send the whole content of a large stream without corrupting the protocol framing`() {
        // Given: large enough to fill the socket buffers many times (regression test for partial writes)
        val content = Random(7).nextBytes(20 * 1024 * 1024)

        // When
        val result = InStream(ByteArrayInputStream(content), 64 * 1024).sendTo(fakeClamd)

        // Then
        assertThat(result).isEqualTo(ScanResult.OK)
        assertThat(fakeClamd.requests.single().streamContent).isEqualTo(content)
    }

    @Test
    fun `should send the whole content of a large stream through a Unix domain socket`() {
        FakeClamd(unixSocket = true).use { clamd ->
            // Given: large enough to fill the socket buffers many times, with a non-blocking channel
            val content = Random(11).nextBytes(20 * 1024 * 1024)

            // When
            val result = InStream(ByteArrayInputStream(content), 64 * 1024).sendTo(clamd)

            // Then
            assertThat(result).isEqualTo(ScanResult.OK)
            assertThat(clamd.requests.single().streamContent).isEqualTo(content)
        }
    }

    @Test
    fun `should skip empty reads of the input stream`() {
        // Given: an input stream returning 0 bytes before returning data
        val content = byteArrayOf(1, 2, 3)
        val inputStream = object : InputStream() {
            private var calls = 0
            private val delegate = ByteArrayInputStream(content)
            override fun read(): Int = delegate.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = if (calls++ == 0) 0 else delegate.read(b, off, len)
        }

        // When
        InStream(inputStream, ClamavClient.DEFAULT_CHUNK_SIZE).sendTo(fakeClamd)

        // Then: no zero-length chunk was sent before the end of the stream
        assertThat(fakeClamd.requests.single().chunks.map { it.size }).containsExactly(3)
    }

    @Test
    fun `should parse a virus found in the stream`() {
        FakeClamd { if (it.command == "INSTREAM") "stream: Eicar-Signature FOUND" else null }.use { clamd ->
            val result = InStream(ByteArrayInputStream(ByteArray(10)), ClamavClient.DEFAULT_CHUNK_SIZE).sendTo(clamd)

            assertThat(result).isEqualTo(ScanResult.VirusFound(mapOf("stream" to listOf("Eicar-Signature"))))
        }
    }

    @Test
    // Reading the response after a reset connection needs the socket implementation of Java 13+ (JEP 353)
    @EnabledForJreRange(min = JRE.JAVA_13)
    fun `should report the daemon error when the stream exceeds its size limit`() {
        // Given: the daemon answers with an error and closes the connection while the content still fits
        // in the socket buffers, so the client finishes sending before reading the response
        FakeClamd(maxStreamLength = 100).use { clamd ->
            assertThatExceptionOfType(StreamSizeLimitException::class.java)
                .isThrownBy { InStream(ByteArrayInputStream(ByteArray(1_000)), 64).sendTo(clamd) }
                .withMessageContaining(FakeClamd.SIZE_LIMIT_RESPONSE)
        }
    }

    @Test
    @EnabledForJreRange(min = JRE.JAVA_13)
    @DisabledOnOs(OS.WINDOWS, disabledReason = "Windows discards the received response when the connection is reset")
    fun `should report the daemon error when the stream exceeds its size limit long before its end`() {
        // Given: the daemon answers with an error and closes the connection while the client is still sending:
        // the next writes fail, and the response sent before the reset is read afterwards
        FakeClamd(maxStreamLength = 100).use { clamd ->
            assertThatExceptionOfType(StreamSizeLimitException::class.java)
                .isThrownBy { InStream(ByteArrayInputStream(ByteArray(20 * 1024 * 1024)), 64).sendTo(clamd) }
                .withMessageContaining(FakeClamd.SIZE_LIMIT_RESPONSE)
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [0, -1])
    fun `should throw exception if chunkSize is less than or equal to 0`(chunkSize: Int) {
        assertThatExceptionOfType(IllegalArgumentException::class.java)
            .isThrownBy { InStream(ByteArrayInputStream(ByteArray(0)), chunkSize) }
    }
}
