package xyz.capybara.clamav.commands.scan

import xyz.capybara.clamav.InvalidResponseException
import xyz.capybara.clamav.ScanFailureException
import xyz.capybara.clamav.StreamSizeLimitException
import xyz.capybara.clamav.commands.Command
import xyz.capybara.clamav.commands.scan.result.ScanResult

internal abstract class ScanCommand : Command<ScanResult>() {

    override fun parseResponse(responseString: String): ScanResult {
        // multi-file scans (CONTSCAN, MULTISCAN) return one line per file
        val lines = responseString.split('\n').filter { it.isNotBlank() }
        val foundLines = lines.mapNotNull(RESPONSE_VIRUS_FOUND_LINE::matchEntire)
        val errorLines = lines.filter(RESPONSE_ERROR_LINE::matches)

        return when {
            foundLines.isNotEmpty() -> {
                // ScanResult.VirusFound cannot hold errors yet: at least, don't drop them silently
                errorLines.forEach { logger.warn("{} - Error reported along with found viruses: {}", commandString, it) }
                // key: file path, value: names of the viruses found in the file
                ScanResult.VirusFound(foundLines.groupBy({ it.groupValues[1] }, { it.groupValues[2] }))
            }
            RESPONSE_SIZE_LIMIT.containsMatchIn(responseString) -> throw StreamSizeLimitException(responseString)
            errorLines.isNotEmpty() -> throw ScanFailureException(responseString)
            lines.isNotEmpty() && lines.all(RESPONSE_OK_LINE::matches) -> ScanResult.OK
            else -> throw InvalidResponseException(responseString)
        }
    }

    companion object {
        private val RESPONSE_OK_LINE = Regex("(.+) OK")
        private val RESPONSE_ERROR_LINE = Regex("(.+) ERROR")
        // e.g. "INSTREAM size limit exceeded. ERROR"
        private val RESPONSE_SIZE_LIMIT = Regex("size limit exceeded.* ERROR", RegexOption.IGNORE_CASE)
        // "<path>: <virus name> FOUND". The path may contain ": " but virus names don't:
        // the greedy path group ends at the last ": " of the line.
        private val RESPONSE_VIRUS_FOUND_LINE = Regex("(.+): (.+) FOUND")
    }
}
