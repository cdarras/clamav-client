package xyz.capybara.clamav

import org.assertj.core.api.BDDAssertions.then
import org.assertj.core.data.MapEntry.entry
import org.junit.jupiter.api.*
import org.junit.jupiter.api.condition.EnabledForJreRange
import org.junit.jupiter.api.condition.JRE
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.testcontainers.containers.BindMode
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.output.Slf4jLogConsumer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import xyz.capybara.clamav.commands.scan.result.ScanResult
import java.io.InputStream
import java.nio.file.Path
import java.nio.file.Paths
import java.util.*
import kotlin.concurrent.schedule
import kotlin.io.path.pathString
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger(ClamavClientIT::class.java)

@Suppress("RECEIVER_NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class ClamavClientIT {

    companion object {
        const val EICAR_SIGNATURE = "Eicar-Signature"
        val LOCAL_EICAR_PATH: Path = Paths.get("test-data", "eicar.txt")
        val LOCAL_SAFE_FILE_PATH: Path = Paths.get("test-data", "safe-file.txt")
        val SERVER_TMP_PATH: Path = Paths.get("/tmp")
        val SERVER_EICAR_PATH: Path = SERVER_TMP_PATH.resolve(Paths.get("eicar.txt"))
        val SERVER_EICAR_COPY_PATH: Path = SERVER_TMP_PATH.resolve(Paths.get("eicar_copy.txt"))
        val SERVER_SAFE_FILE_PATH: Path = SERVER_TMP_PATH.resolve(Paths.get("safe-file.txt"))

        @Container
        @JvmStatic
        private val clamavContainer = KGenericContainer("clamav/clamav")
            .withLogConsumer(Slf4jLogConsumer(logger))
            .withClasspathResourceMapping(LOCAL_EICAR_PATH.pathString, SERVER_EICAR_PATH.pathString, BindMode.READ_ONLY)
            .withClasspathResourceMapping(
                LOCAL_EICAR_PATH.pathString,
                SERVER_EICAR_COPY_PATH.pathString,
                BindMode.READ_ONLY
            )
            .withClasspathResourceMapping(
                LOCAL_SAFE_FILE_PATH.pathString,
                SERVER_SAFE_FILE_PATH.pathString,
                BindMode.READ_ONLY
            )
            .withExposedPorts(ClamavClient.DEFAULT_SERVER_PORT)

        @BeforeAll
        @JvmStatic
        fun initClamavClient() {
            val clamavServerHost = clamavContainer.host
            val clamavServerPort = clamavContainer.getMappedPort(ClamavClient.DEFAULT_SERVER_PORT)
            clamavClient = ClamavClient.builder().host(clamavServerHost).port(clamavServerPort).build()
        }

        private lateinit var clamavClient: ClamavClient
    }

    @Test
    fun `should be able to ping a ClamAV server`() {
        assertDoesNotThrow {
            clamavClient.ping()
        }
    }

    @Test
    fun `should get the version of a ClamAV server`() {
        val version = assertDoesNotThrow {
            clamavClient.version()
        }

        // Then
        then(version).isNotEmpty
    }

    @Test
    fun `should get statistics from a ClamAV server`() {
        val stats = assertDoesNotThrow {
            clamavClient.stats()
        }

        // Then
        then(stats).isNotEmpty
    }

    @Test
    fun `should reload the virus databases of a ClamAV server`() {
        assertDoesNotThrow {
            clamavClient.reloadVirusDatabases()
        }
    }

    @Test
    @Order(Int.MAX_VALUE)
    fun `should be able to shut down a ClamAV server`() {
        assertDoesNotThrow {
            clamavClient.shutdownServer()
        }

        // Then
        Timer().schedule(5000) {
            then(clamavClient.isReachable()).isFalse
        }
    }

    @Test
    fun `should detect a virus (EICAR test file) in a content sent through an input stream to a ClamAV server`() {
        // Given
        val eicar = javaClass.getResource("/$LOCAL_EICAR_PATH").readBytes()

        val virusFound = assertDoesNotThrow {
            clamavClient.scan(eicar.inputStream())
        }

        // Then
        then(virusFound).isExactlyInstanceOf(ScanResult.VirusFound::class.java)
        with(virusFound as ScanResult.VirusFound) {
            then(this.foundViruses).containsOnly(entry("stream", listOf(EICAR_SIGNATURE)))
        }
    }

    @Test
    fun `should detect no viruses in a safe content sent through an input stream to a ClamAV server`() {
        // Given
        val safeContent = javaClass.getResource("/$LOCAL_SAFE_FILE_PATH").readBytes()

        val virusFound = assertDoesNotThrow {
            clamavClient.scan(safeContent.inputStream())
        }

        // Then
        then(virusFound).isExactlyInstanceOf(ScanResult.OK::class.java)
    }

    @Test
    fun `should detect a virus (EICAR test file) in a file copied to a ClamAV server`() {
        val virusFound = assertDoesNotThrow {
            clamavClient.scanServerPath(SERVER_EICAR_PATH)
        }

        // Then
        then(virusFound).isExactlyInstanceOf(ScanResult.VirusFound::class.java)
        with(virusFound as ScanResult.VirusFound) {
            then(this.foundViruses).containsOnly(entry(SERVER_EICAR_PATH.pathString, listOf(EICAR_SIGNATURE)))
        }
    }

    @Test
    fun `should detect no viruses in a safe file copied to a ClamAV server`() {
        val virusFound = assertDoesNotThrow {
            clamavClient.scanServerPath(SERVER_SAFE_FILE_PATH)
        }
        // Then
        then(virusFound).isExactlyInstanceOf(ScanResult.OK::class.java)
    }

    @Test
    fun `should detect the first found virus (EICAR test file) in a directory copied to a ClamAV server`() {
        val virusFound = assertDoesNotThrow {
            clamavClient.scanServerPath(SERVER_TMP_PATH)
        }

        // Then
        then(virusFound).isExactlyInstanceOf(ScanResult.VirusFound::class.java)
        with(virusFound as ScanResult.VirusFound) {
            // SCAN stops at the first infected file, and the order in which clamd walks the directory is not
            // guaranteed: either copy of the EICAR test file may be reported, but only one of them
            then(this.foundViruses).hasSize(1)
            then(this.foundViruses.keys.single()).isIn(SERVER_EICAR_PATH.pathString, SERVER_EICAR_COPY_PATH.pathString)
            then(this.foundViruses.values.single()).containsExactly(EICAR_SIGNATURE)
        }
    }

    @Test
    fun `should detect all viruses (EICAR test files) in a directory copied to a ClamAV server`() {
        val virusFound = assertDoesNotThrow {
            clamavClient.scanServerPath(SERVER_TMP_PATH, continueScan = true)
        }

        // Then
        then(virusFound).isExactlyInstanceOf(ScanResult.VirusFound::class.java)
        with(virusFound as ScanResult.VirusFound) {
            then(this.foundViruses).containsExactlyInAnyOrderEntriesOf(
                mapOf(
                    SERVER_EICAR_PATH.pathString to listOf(EICAR_SIGNATURE),
                    SERVER_EICAR_COPY_PATH.pathString to listOf(EICAR_SIGNATURE)
                )
            )
        }
    }

    @Test
    fun `should detect all viruses (EICAR test files) in a directory copied to a ClamAV server (parallel scan)`() {
        val virusFound = assertDoesNotThrow {
            clamavClient.parallelScanServerPath(SERVER_TMP_PATH)
        }

        // Then
        then(virusFound).isExactlyInstanceOf(ScanResult.VirusFound::class.java)
        with(virusFound as ScanResult.VirusFound) {
            then(this.foundViruses).containsExactlyInAnyOrderEntriesOf(
                mapOf(
                    SERVER_EICAR_PATH.pathString to listOf(EICAR_SIGNATURE),
                    SERVER_EICAR_COPY_PATH.pathString to listOf(EICAR_SIGNATURE)
                )
            )
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 7, 64])
    fun `should detect a virus (EICAR test file) whose signature is split across many chunks`(chunkSize: Int) {
        // Given: the 68 bytes of the EICAR test file, sent in chunks smaller than the signature itself
        val eicar = javaClass.getResource("/$LOCAL_EICAR_PATH").readBytes()

        val virusFound = assertDoesNotThrow {
            ClamavClient.builder().host(clamavClient.host).port(clamavClient.port).chunkSize(chunkSize).build()
                .scan(eicar.inputStream())
        }

        // Then: the daemon reassembles the stream before scanning it
        then(virusFound).isEqualTo(ScanResult.VirusFound(mapOf("stream" to listOf(EICAR_SIGNATURE))))
    }

    @Test
    // Reading the response after a reset connection needs the socket implementation of Java 13+ (JEP 353)
    @EnabledForJreRange(min = JRE.JAVA_13)
    fun `should report that a stream exceeds the size limit of a ClamAV server`() {
        // Given: 1 GiB of zeros, generated on the fly, far above the default StreamMaxLength of clamd
        val oneGibibyte = object : InputStream() {
            private var remaining = 1L shl 30
            override fun read(): Int = if (remaining-- > 0) 0 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(len.toLong(), remaining).toInt()
                b.fill(0, off, off + count)
                remaining -= count
                return count
            }
        }

        // When / Then
        assertThrows<StreamSizeLimitException> { clamavClient.scan(oneGibibyte) }
    }

    @Test
    fun `should detect a virus in a file copied to a ClamAV server (all-match scan)`() {
        val virusFound = assertDoesNotThrow {
            clamavClient.allMatchScanServerPath(SERVER_EICAR_PATH)
        }

        then(virusFound).isEqualTo(
            ScanResult.VirusFound(mapOf(SERVER_EICAR_PATH.pathString to listOf(EICAR_SIGNATURE)))
        )
    }

    @Test
    fun `should stop at the first infected file of a directory copied to a ClamAV server (all-match scan)`() {
        val virusFound = assertDoesNotThrow {
            clamavClient.allMatchScanServerPath(SERVER_TMP_PATH)
        }

        then(virusFound).isExactlyInstanceOf(ScanResult.VirusFound::class.java)
        with(virusFound as ScanResult.VirusFound) {
            // the order in which clamd walks the directory is not guaranteed: either copy may be reported
            then(this.foundViruses).hasSize(1)
            then(this.foundViruses.keys.single()).isIn(SERVER_EICAR_PATH.pathString, SERVER_EICAR_COPY_PATH.pathString)
            then(this.foundViruses.values.single()).containsExactly(EICAR_SIGNATURE)
        }
    }

    class KGenericContainer(imageName: String) : GenericContainer<KGenericContainer>(imageName)


}
