# Changelog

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
