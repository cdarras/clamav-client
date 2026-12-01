package xyz.capybara.clamav

import org.assertj.core.api.BDDAssertions.then
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.jar.JarFile
import kotlin.streams.toList

/**
 * Checks the jar built by the `package` phase (integration tests run after it).
 */
class JarManifestIT {

    private val builtJar: Path
        get() = Files.list(Paths.get("target")).use { files ->
            files.toList().single {
                val name = it.fileName.toString()
                name.startsWith("clamav-client-") && name.endsWith(".jar") &&
                        !name.endsWith("-sources.jar") && !name.endsWith("-javadoc.jar")
            }
        }

    @Test
    fun `should declare a stable module name for the Java module system`() {
        JarFile(builtJar.toFile()).use { jar ->
            then(jar.manifest.mainAttributes.getValue("Automatic-Module-Name")).isEqualTo("xyz.capybara.clamav")
        }
    }
}
