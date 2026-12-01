package xyz.capybara.clamav.commands.scan.result

/**
 * Result of a scan: [OK] when no virus has been found, [VirusFound] otherwise.
 *
 * In Kotlin, use `when (result) { ... }`. From Java 21, use an exhaustive pattern-matching `switch`:
 *
 * ```java
 * switch (result) {
 *     case ScanResult.OK ok -> ...
 *     case ScanResult.VirusFound found -> found.getFoundViruses() ...
 * }
 * ```
 */
sealed class ScanResult {

    /** No virus has been found. */
    data object OK : ScanResult()

    /**
     * At least one virus has been found.
     *
     * @property foundViruses key: path of the infected file (`stream` for scanned contents),
     *                        value: names of the viruses found in the file
     * @property errors       errors reported by a multi-file scan of a server-side directory, along with the viruses
     *                        found in other files. Key: path of the file, value: error message
     */
    data class VirusFound @JvmOverloads constructor(
        val foundViruses: Map<String, List<String>>,
        val errors: Map<String, String> = emptyMap(),
    ) : ScanResult()
}
