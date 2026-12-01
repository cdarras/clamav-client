# Changelog

## 3.0.0

Java 17 is now required. The 2.x versions, which support Java 8, are maintained on the `2.x` branch.

### Features

- Builder: `ClamavClient.builder()...build()` replaces the constructors (#44).
- Separate connect and read timeouts, as `java.time.Duration`. The connect timeout defaults to 10 seconds (#45).
- Unix domain sockets: `ClamavClient.builder().unixSocket(path)` (#43).
- TLS through a proxy such as stunnel: `ClamavClient.builder().socketFactory(SSLSocketFactory.getDefault())` (#19).
- Scan of local files and byte arrays: `scan(Path)` and `scan(byte[])` (#42).
- All-match scan of server-side files, which reports every signature matching the infected file:
  `allMatchScanServerPath(...)` (#47).
- `ScanResult.VirusFound.errors`: errors reported by a server-side directory scan along with the found viruses (#47).
- Public exception hierarchy, thrown directly instead of being wrapped in a `ClamavException` (#46).
- `ScanResult` is a sealed class for Java too: exhaustive pattern-matching `switch` from Java 21.

### Build

- Kotlin 2.4, slf4j 2.0, logback 1.6, JUnit 6, Testcontainers 2 (#41).
- CI on JDK 17, 21 and 25.

### Migrating from 2.x

| 2.x | 3.0 |
|---|---|
| `new ClamavClient("host", 3310, Platform.UNIX)` | `ClamavClient.builder().host("host").port(3310).serverPlatform(Platform.UNIX).build()` |
| `new ClamavClient(socketAddress)` | `ClamavClient.builder().address(socketAddress).build()` |
| `ClamavClient.builder()...timeout(duration)` (2.4.0) | `.connectTimeout(Duration)` and `.readTimeout(Duration)` |
| `timeoutMillis` constructor argument | `.connectTimeout(Duration)` and `.readTimeout(Duration)` |
| `scan(inputStream, chunkSize)` | `.chunkSize(chunkSize)` on the builder, then `scan(inputStream)` |
| `scan(path)`, `scan(path, continueScan)`: file **on the server** | `scanServerPath(path)`, `scanServerPath(path, continueScan)` |
| `parallelScan(path)` | `parallelScanServerPath(path)` |
| `isReachable(int timeoutMillis)` | `isReachable(Duration timeout)` |
| `catch (ClamavException e)` then inspect `e.getCause()` | catch the specific subclass: `ClamavTimeoutException`, `StreamSizeLimitException`... |
| `CommunicationException` | `ClamavCommunicationException` (and `ClamavTimeoutException`) |
| `UnknownCommandException` | `UnsupportedCommandException` |
| `InvalidOptionValueException` | `IllegalArgumentException`, thrown by the builder |
| `ScanResult.VirusFound.foundViruses`: `Map<String, Collection<String>>` | `Map<String, List<String>>` |

Be careful with `scan(Path)`: in 3.0, it reads a **local** file and sends its content to the daemon.
Code that scanned server-side files with `scan(Path)` must use `scanServerPath(Path)`.

## 2.3.0

### Features

- `StreamSizeLimitException` (a `ScanFailureException`) when a stream exceeds the `StreamMaxLength` limit of the
  daemon. When the daemon closes the connection before the end of the stream, its response is now read instead of
  reporting a communication error. This needs Java 13+ (the socket implementation of older versions cannot read
  the response after a reset connection) and does not work on Windows, which discards the response: in these
  cases, large streams still fail with a `CommunicationException`, as before.
- Automatic module name `xyz.capybara.clamav` for the Java module system.
- Default chunk size for stream scanning raised from 2 KiB to 64 KiB.

### Fixes

- File paths containing `": "` are no longer cut in the scan results.
- Errors reported along with found viruses by multi-file scans are logged as warnings instead of being silently
  dropped. A response mixing `OK` and `ERROR` lines now fails with a `ScanFailureException` instead of an
  `InvalidResponseException`.

### Tests

- Integration tests: EICAR signature split across chunks of 1, 7 and 64 bytes (#9), stream size limit.

## 2.2.0

### Fixes

- Streams sent with `scan(InputStream)` are always written completely. Partial socket writes could corrupt the
  `INSTREAM` protocol framing, which made the daemon report `INSTREAM: Size limit reached` with a huge requested
  size for small files, especially with virtual threads or on Kubernetes (#32, #35).
- The host name of the daemon is resolved on every connection instead of once when the client is created, so the
  client reaches a daemon whose IP address changed without having to be recreated (#20).
- `scan(InputStream)` can be called again from Java without the `chunkSize` argument, and `isReachable()` without
  the `timeout` argument.
- `isReachable()` returns `false` instead of throwing when the host name cannot be resolved.
- Kotlin upgraded: fixes CVE-2022-24329 (#16).

### Features

- Optional timeout (`timeoutMillis`) bounding the connection and every read of every command (#15, #37).
  Default: no timeout, as before.
- Configurable chunk size for stream scanning (#28, #29).

### Build

- Kotlin 2.1, still targeting Java 8. The `kotlin-logging` dependency was removed: the library logs through SLF4J directly.
- Builds and tests on JDK 8, 17 and 21.
- Publication to Maven Central through the Central Portal.
