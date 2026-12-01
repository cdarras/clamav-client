package xyz.capybara.clamav.commands.scan

internal class MultiScan(private val path: String) : ScanCommand() {
    override val commandString
        get() = "MULTISCAN"

    override val format
        get() = CommandFormat.NEW_LINE

    override val commandArgument: String
        get() = path
}
