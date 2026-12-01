package xyz.capybara.clamav.commands.scan

/**
 * Scans a server-side file/directory and reports every signature matching the infected file, not only the first one.
 * The scan of a directory stops at the first infected file.
 */
internal class AllMatchScan(private val path: String) : ScanCommand() {
    override val commandString
        get() = "ALLMATCHSCAN"

    override val format
        get() = CommandFormat.NEW_LINE

    override val commandArgument: String
        get() = path
}
