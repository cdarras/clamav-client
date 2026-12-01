package xyz.capybara.clamav.commands.scan

internal class Scan(private val path: String) : ScanCommand() {
    override val commandString
        get() = "SCAN"

    override val format
        get() = CommandFormat.NULL_CHAR

    override val commandArgument: String
        get() = path
}
