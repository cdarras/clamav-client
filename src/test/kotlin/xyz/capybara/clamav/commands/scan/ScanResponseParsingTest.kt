package xyz.capybara.clamav.commands.scan

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatExceptionOfType
import org.junit.jupiter.api.Test
import xyz.capybara.clamav.ClamavClient
import xyz.capybara.clamav.ClamavException
import xyz.capybara.clamav.FakeClamd
import xyz.capybara.clamav.Platform
import xyz.capybara.clamav.ScanFailureException
import xyz.capybara.clamav.StreamSizeLimitException
import xyz.capybara.clamav.commands.scan.result.ScanResult
import java.nio.file.Paths

class ScanResponseParsingTest {

    private fun scanWithResponse(response: String, continueScan: Boolean = true): ScanResult {
        val scanCommands = setOf("CONTSCAN", "SCAN")
        return FakeClamd { request ->
            if (request.command.substringBefore(' ') in scanCommands) response else FakeClamd.defaultResponse(request)
        }.use { clamd ->
            ClamavClient(clamd.address, Platform.UNIX).scan(Paths.get("/data"), continueScan)
        }
    }

    @Test
    fun `should parse a clean file`() {
        assertThat(scanWithResponse("/data/file.txt: OK", continueScan = false)).isEqualTo(ScanResult.OK)
    }

    @Test
    fun `should parse viruses found in several files`() {
        val result = scanWithResponse(
            "/data/a.txt: Eicar-Signature FOUND\n" +
                    "/data/b.zip: Eicar-Signature FOUND\n" +
                    "/data/b.zip: Win.Test.Other FOUND"
        )

        assertThat(result).isEqualTo(
            ScanResult.VirusFound(
                mapOf(
                    "/data/a.txt" to listOf("Eicar-Signature"),
                    "/data/b.zip" to listOf("Eicar-Signature", "Win.Test.Other")
                )
            )
        )
    }

    @Test
    fun `should keep the whole path of a file whose name contains a colon followed by a space`() {
        val result = scanWithResponse("/data/report: 2026/notes: draft.txt: Eicar-Signature FOUND")

        assertThat(result).isEqualTo(
            ScanResult.VirusFound(mapOf("/data/report: 2026/notes: draft.txt" to listOf("Eicar-Signature")))
        )
    }

    @Test
    fun `should still return the found viruses when errors are reported for other files`() {
        val result = scanWithResponse(
            "/data/a.txt: Eicar-Signature FOUND\n" +
                    "/data/locked.txt: Access denied. ERROR"
        )

        assertThat(result).isEqualTo(ScanResult.VirusFound(mapOf("/data/a.txt" to listOf("Eicar-Signature"))))
    }

    @Test
    fun `should fail when errors are reported without any virus found`() {
        assertThatExceptionOfType(ClamavException::class.java)
            .isThrownBy { scanWithResponse("/data/a.txt: OK\n/data/locked.txt: Access denied. ERROR") }
            .withCauseExactlyInstanceOf(ScanFailureException::class.java)
    }

    @Test
    fun `should fail with a dedicated exception when the daemon size limit is exceeded`() {
        assertThatExceptionOfType(ClamavException::class.java)
            .isThrownBy { scanWithResponse(FakeClamd.SIZE_LIMIT_RESPONSE) }
            .withCauseExactlyInstanceOf(StreamSizeLimitException::class.java)
    }
}
