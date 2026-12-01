package xyz.capybara.clamav.commands.scan

internal class ContScan(private val path: String) : ScanCommand() {
    override val commandString
        get() = "CONTSCAN"

    override val format
        get() = CommandFormat.NEW_LINE

    override val commandArgument: String
        get() = path
}
