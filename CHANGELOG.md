# Changelog

## 2.4.0

### Features

- `ClamavClient.builder()`: host, port or address, server platform, timeout and chunk size (#44). The chunk size set
  on the builder is used by `scan(InputStream)` when no chunk size is given.
- The constructors of `ClamavClient` are deprecated: they are removed in 3.0.0. The builder of 3.0.0 has the same
  methods, except `timeout`, replaced by separate `connectTimeout` and `readTimeout` settings.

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
