package xyz.capybara.clamav

import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Parent of every exception thrown by [ClamavClient] when a command fails.
 */
open class ClamavException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * The ClamAV daemon could not be reached, or the connection failed while a command was running.
 */
open class ClamavCommunicationException(message: String, cause: Throwable?) : ClamavException(message, cause) {
    constructor(cause: IOException) : this("Error while communicating with the ClamAV daemon: ${cause.message}", cause)
}

/**
 * The connection to the ClamAV daemon, or a read of its response, did not complete within the configured timeout.
 */
class ClamavTimeoutException(cause: SocketTimeoutException) :
    ClamavCommunicationException("Timeout while communicating with the ClamAV daemon: ${cause.message}", cause)

/**
 * The ClamAV daemon sent a response that the client does not understand.
 */
class InvalidResponseException(val response: String) : ClamavException("Invalid response: $response")

/**
 * The ClamAV daemon reported an error while scanning (`... ERROR` response).
 */
open class ScanFailureException(val response: String) : ClamavException("Scan failure: $response")

/**
 * The content sent to the ClamAV daemon is larger than its `StreamMaxLength` limit.
 * Raise that limit in the daemon configuration, or scan the content in smaller parts.
 *
 * When the daemon closes the connection before the end of the stream, which is the usual case for large contents,
 * this exception is not raised on Windows, which discards the response: a [ClamavCommunicationException] is
 * raised instead.
 */
class StreamSizeLimitException(response: String) : ScanFailureException(response)

/**
 * The ClamAV daemon does not support the command (missing from its `VERSIONCOMMANDS`, or `UNKNOWN COMMAND`).
 */
class UnsupportedCommandException(val command: String) : ClamavException("Command not supported by the ClamAV daemon: $command")

/** Converts a network error into the matching [ClamavCommunicationException]. */
internal fun IOException.toClamavException(): ClamavCommunicationException =
    if (this is SocketTimeoutException) ClamavTimeoutException(this) else ClamavCommunicationException(this)
