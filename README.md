# Java ClamAV Client Library
[![Build Status](https://github.com/cdarras/clamav-client/actions/workflows/maven.yml/badge.svg?branch=master)](https://github.com/cdarras/clamav-client/actions/workflows/maven.yml) [![Maven Central](https://img.shields.io/maven-central/v/xyz.capybara/clamav-client.svg)](https://search.maven.org/#search%7Cga%7C1%7Cg%3A%22xyz.capybara%22%20AND%20a%3A%22clamav-client%22)

A simple yet efficient Java client library for the [ClamAV antivirus](https://www.clamav.net/) daemon.

## Pre-requisites

This library requires a JDK version 8 or higher.

## Installing

### With Maven
Add this dependency to the `<dependencies>` section of your `pom.xml` file:

```xml
<dependency>
    <groupId>xyz.capybara</groupId>
    <artifactId>clamav-client</artifactId>
    <version>2.4.0</version>
</dependency>
```

### With Gradle
Add this dependency to the `dependencies` section of your `build.gradle` file:

```gradle
implementation 'xyz.capybara:clamav-client:2.4.0'
```

### Manually
Alternatively, you can download the jar file of this library directly from the Maven Central Repository website and add it to the classpath of your application: [Download page](http://search.maven.org/#search|gav|1|g%3A%22xyz.capybara%22%20AND%20a%3A%22clamav-client%22).

## Usage

After the library has been added to your build, create a client with its builder. Every setting has a default value:
the following client connects to `localhost:3310`, the default ClamAV daemon port.

```java
ClamavClient client = ClamavClient.builder().build();
```

The available settings:

```java
ClamavClient client = ClamavClient.builder()
    .host("clamav")                     // default: localhost, resolved again on every connection
    .port(3311)                         // default: 3310
    .timeout(Duration.ofMinutes(5))     // default: none
    .chunkSize(64 * 1024)               // size of the chunks sent by scan(InputStream), default: 64 KiB
    .serverPlatform(Platform.UNIX)      // path separator of the daemon, default: the platform of this JVM
    .build();
```

The constructors of `ClamavClient` are deprecated since 2.4.0 and removed in 3.0.0.

**Be careful** if you intend to use the functionality of scan of a file/directory on the server filesystem and if the ClamAV daemon is running on an OS having a different path separator than the OS on which your Java application is running
(for example, if your Java application is running on a Windows platform but the ClamAV daemon is running on a remote UNIX platform):
set the `serverPlatform` of the client. By default, the chosen file separator will be the one of the platform your Java application is running on.

### Timeout

By default, the client waits indefinitely for the ClamAV daemon. To avoid blocking a thread forever when the daemon
hangs or the network silently drops the connection, set a timeout. It bounds the connection and every read of every
command. Choose a value long enough for the daemon to scan your largest files: a scan which takes longer fails with a
`ClamavException`. In 3.0.0, it is replaced by separate `connectTimeout` and `readTimeout` settings.

The host name of the daemon is resolved on every connection, so the client keeps working when the IP address
of the daemon changes (for example when its container is restarted).

### Commands

#### Scan commands

```java
ScanResult scan(InputStream inputStream)
ScanResult scan(InputStream inputStream, int chunkSize)
```

Scans an `InputStream` and sends a response as soon as a virus has been found. The `chunkSize` can be used to control the size of the chunks sent to ClamAV. Defaults to `65536` bytes (64 KiB).

The ClamAV daemon refuses streams larger than its `StreamMaxLength` setting: the scan then fails with a `ClamavException` caused by a `StreamSizeLimitException`. For large contents, the daemon closes the connection before the end of the stream: the `StreamSizeLimitException` is then only reported on Java 13 and higher, and not on Windows: older Java versions and Windows report a `CommunicationException`. Raise that limit in `clamd.conf` if you need to scan larger contents.

```java
ScanResult scan(Path path)
```

Scans a file/directory on the filesystem of the ClamAV daemon and sends a response as soon as a virus has been found.

```java
ScanResult scan(Path path, boolean continueScan)
```

Scans a file/directory on the filesystem of the ClamAV daemon and may continue the scan to the end even if a virus has been found, depending on the `continueScan` argument.

```java
ScanResult parallelScan(Path path)
```

Scans a file/directory on the filesystem of the ClamAV daemon and will continue the scan to the end even if a virus has been found.
This method may improve performances on SMP systems by performing a multi-threaded scan.

#### Scan result

The `ScanResult` object returned by the scan commands can be of two types:

1. `OK`: if no viruses have been found,
2. `VirusFound`: if viruses have been found. Information about the infected files are stored in the `foundViruses` member map filled as following:
  - Key: infected file path
  - Value: list of viruses found in the file

#### Usage of the scan result

In Java:
```java
if (scanResult instanceof ScanResult.OK) {
    // OK
} else if (scanResult instanceof ScanResult.VirusFound) {
    Map<String, Collection<String>> viruses = ((ScanResult.VirusFound) scanResult).getFoundViruses();
}
```

The same code in Kotlin would be much more readable, thanks to the `when` keyword and the smart-casting ability of the language:
```kotlin
when (scanResult) {
    is ScanResult.OK -> // OK
    is ScanResult.VirusFound -> scanResult.foundViruses
}
```

#### Admin commands

```java
void reloadVirusDatabases()
```

Triggers the virus databases reloading by the ClamAV daemon.

```java
void shutdownServer()
```

Immediately shutdowns the ClamAV daemon.

#### Other commands

```java
void ping()
```

Pings the ClamAV daemon. If a correct response has been received, the method simply returns. Otherwise, a `ClamavException` exception is thrown.

```java
String version()
```

Requests the version of the ClamAV daemon.

```java
String stats()
```

Requests stats from the ClamAV daemon.

### Java module system

The jar declares the automatic module name `xyz.capybara.clamav`:

```java
module my.application {
    requires xyz.capybara.clamav;
}
```

## Building from sources

To build this library from its sources, an installation of Maven is required.
Clone this repository and launch its build with the Maven command:

```maven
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
