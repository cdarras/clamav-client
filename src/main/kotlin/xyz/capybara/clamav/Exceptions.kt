package xyz.capybara.clamav

class ClamavException(cause: Throwable) : RuntimeException(cause)

class CommunicationException(cause: Throwable) : RuntimeException("Error while communicating with the server", cause)

class InvalidResponseException(responseString: String) : RuntimeException(String.format("Invalid response: %s", responseString))

open class ScanFailureException(responseString: String) : RuntimeException(String.format("Scan failure: %s", responseString))

/**
 * The content sent with [ClamavClient.scan] is larger than the `StreamMaxLength` limit of the ClamAV daemon.
 * Raise that limit in the daemon configuration, or scan the content in smaller parts.
 *
 * When the daemon closes the connection before the end of the stream, which is the usual case for large contents,
 * this exception is only raised on Java 13+ and not on Windows: older Java versions and Windows report a
 * [CommunicationException] instead.
 */
class StreamSizeLimitException(responseString: String) : ScanFailureException(responseString)

class UnknownCommandException(command: String) : RuntimeException(String.format("Unknown command: %s", command))

class UnsupportedCommandException(command: String) : RuntimeException(String.format("Unsupported command: %s", command))

class InvalidOptionValueException(command: String, option: String, detail: String)
    : RuntimeException(String.format("Command: %s Option: %s %s", command, option, detail))