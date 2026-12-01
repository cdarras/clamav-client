# Java ClamAV Client Library
[![Build Status](https://github.com/cdarras/clamav-client/actions/workflows/maven.yml/badge.svg?branch=master)](https://github.com/cdarras/clamav-client/actions/workflows/maven.yml) [![Maven Central](https://img.shields.io/maven-central/v/xyz.capybara/clamav-client.svg)](https://search.maven.org/#search%7Cga%7C1%7Cg%3A%22xyz.capybara%22%20AND%20a%3A%22clamav-client%22)

A simple yet efficient Java client library for the [ClamAV antivirus](https://www.clamav.net/) daemon (clamd).

## Pre-requisites

This library requires Java 17 or higher.

The 2.x versions support Java 8: their maintenance branch is [`2.x`](https://github.com/cdarras/clamav-client/tree/2.x).
Coming from 2.x? See the [migration notes](CHANGELOG.md#migrating-from-2x).

## Installing

### With Maven
Add this dependency to the `<dependencies>` section of your `pom.xml` file:

```xml
<dependency>
    <groupId>xyz.capybara</groupId>
    <artifactId>clamav-client</artifactId>
    <version>3.0.0</version>
</dependency>
```

### With Gradle
Add this dependency to the `dependencies` section of your `build.gradle` file:

```gradle
implementation 'xyz.capybara:clamav-client:3.0.0'
```

The library logs through [SLF4J](https://www.slf4j.org/), which must be on the classpath of your application.

## Usage

### Creating a client

Create a client with its builder. Every setting has a default value: the following client connects to `localhost:3310`.

```java
ClamavClient client = ClamavClient.builder().build();
```

The available settings:

```java
ClamavClient client = ClamavClient.builder()
    .host("clamav")                        // default: localhost, resolved again on every connection
    .port(3310)                            // default: 3310
    .connectTimeout(Duration.ofSeconds(5)) // default: 10 seconds
    .readTimeout(Duration.ofMinutes(5))    // default: none
    .chunkSize(64 * 1024)                  // size of the chunks sent to scan contents, default: 64 KiB
    .serverPlatform(Platform.UNIX)         // path separator of the daemon, default: the platform of this JVM
    .build();
```

The client is immutable and thread-safe: every command opens its own connection to the daemon.

#### Timeouts

The **connect timeout** bounds the connection to the daemon. The **read timeout** bounds every wait for data from the
daemon: without it, a hung daemon or a connection silently dropped by the network blocks the calling thread forever.
Choose a read timeout long enough for the daemon to scan your largest contents. `Duration.ZERO` means no timeout.

#### Unix domain socket

When clamd only listens on a Unix domain socket (`LocalSocket` setting of `clamd.conf`), for example in a sidecar
container sharing a volume with your application:

```java
ClamavClient client = ClamavClient.builder()
    .unixSocket(Paths.get("/var/run/clamav/clamd.ctl"))
    .readTimeout(Duration.ofMinutes(5))
    .build();
```

#### TLS

clamd does not support TLS. To reach it through a TLS proxy such as [stunnel](https://www.stunnel.org/), give the
builder an `SSLSocketFactory`:

```java
ClamavClient client = ClamavClient.builder()
    .host("clamav.example.com").port(3311)
    .socketFactory(SSLSocketFactory.getDefault())
    .build();
```

### Scanning local contents

These methods send the content to the daemon, which scans it in memory:

```java
ScanResult scan(InputStream inputStream) // read until its end, not closed
ScanResult scan(byte[] content)
ScanResult scan(Path file)               // a file on the filesystem of your application
```

The daemon refuses contents larger than its `StreamMaxLength` setting: the scan then fails with a
`StreamSizeLimitException`. Raise that limit in `clamd.conf` to scan larger contents. On Windows, a content much larger
than the limit makes the daemon reset the connection before its response can be read: a
`ClamavCommunicationException` is thrown instead.

### Scanning files on the server

These methods ask the daemon to scan a file or directory located **on its own filesystem**:

```java
ScanResult scanServerPath(Path path)                          // stops at the first virus found
ScanResult scanServerPath(Path path, boolean continueScan)    // continueScan: scans the whole directory
ScanResult parallelScanServerPath(Path path)                  // whole directory, with several threads
ScanResult allMatchScanServerPath(Path path)                  // every signature matching the first infected file
```

Each method also accepts a `String` path, sent as is. A `Path` is converted with the separator of the
`serverPlatform` of the client: set it when the daemon runs on another platform than your application
(for example `Platform.UNIX` when your application runs on Windows and the daemon on Linux).

### Scan result

A `ScanResult` is either:

1. `ScanResult.OK`: no virus has been found,
2. `ScanResult.VirusFound`: viruses have been found.
  - `foundViruses`: key: path of the infected file (`stream` for scanned contents), value: names of the viruses found in the file
  - `errors`: errors reported by a scan of a server-side directory for other files. Key: path of the file, value: error message

`ScanResult` is a sealed class. From Java 21:

```java
switch (client.scan(inputStream)) {
    case ScanResult.OK ok -> accept();
    case ScanResult.VirusFound found -> reject(found.getFoundViruses());
}
```

In Kotlin:

```kotlin
when (val result = client.scan(inputStream)) {
    is ScanResult.OK -> accept()
    is ScanResult.VirusFound -> reject(result.foundViruses)
}
```

### Errors

Every command throws a subclass of `ClamavException` (an unchecked exception) when it fails:

| Exception | Cause |
|---|---|
| `ClamavCommunicationException` | The daemon cannot be reached, or the connection failed |
| `ClamavTimeoutException` | A `ClamavCommunicationException`: the connect or read timeout expired |
| `ScanFailureException` | The daemon reported an error while scanning (`... ERROR`) |
| `StreamSizeLimitException` | A `ScanFailureException`: the content is larger than the `StreamMaxLength` of the daemon |
| `UnsupportedCommandException` | The daemon does not support the command |
| `InvalidResponseException` | The daemon sent a response that the client does not understand |

### Other commands

```java
void ping()                  // throws a ClamavException if the daemon does not answer correctly
boolean isReachable()        // or isReachable(Duration timeout): true if a connection can be established
String version()             // version of the daemon
String stats()               // statistics of the daemon
void reloadVirusDatabases()  // reloads the virus databases
void shutdownServer()        // immediately shuts down the daemon
```

### Java module system

The jar declares the automatic module name `xyz.capybara.clamav`:

```java
module my.application {
    requires xyz.capybara.clamav;
}
```

## Building from sources

To build this library from its sources, Java 17 or higher and Maven are required.
Clone this repository and launch its build with the Maven command:

```shell
mvn clean package
```

If the build is successful, the jar file of the library will be found into the `target` directory.

The integration tests (`mvn verify`) start a ClamAV daemon in a container: they require Docker.

## Releasing

Releases are published to Maven Central by the `release` GitHub workflow when a `clamav-client-X.Y.Z` tag is pushed:

```shell
mvn release:prepare
```

This sets the release version, tags it, sets the next development version and pushes everything.
The workflow needs the following repository secrets: `CENTRAL_USERNAME` and `CENTRAL_TOKEN` (a user token of the
[Central Portal](https://central.sonatype.com/)), `GPG_PRIVATE_KEY` (armored private key) and `GPG_PASSPHRASE`.

## Contributing

Feel free to fork this repository and submit pull requests :)

You can also submit issues in case of bugs or feature requests.

## Licensing

The code in this project is licensed under MIT license.
The content of the license can be found in the `LICENSE` file under the root of this repository.
