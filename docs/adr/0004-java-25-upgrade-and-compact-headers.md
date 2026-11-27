# ADR-0004: Upgrade Runtime & Build Toolchain to Java 25 LTS and Gradle 9.9.2

**Status:** Accepted

## Context
JRedis initially targeted Java 21 LTS and Gradle 8.8. In an in-memory key-value store, object header overhead on small heap objects (`ByteArrayWrapper`, `RedisObject`, `byte[]`, `HashMap$Node`) accounts for a measurable fraction of total heap memory. Additionally, Gradle 8.x lacks support for running the build daemon natively on Java 25.

## Decision
1. Upgrade the Java toolchain, CI pipeline (`ubuntu-latest` + Temurin 25), and container images (`eclipse-temurin:25-jdk-noble` / `25-jre-noble`) to **Java 25 LTS**.
2. Enable **Compact Object Headers** (`-XX:+UseCompactObjectHeaders`, JEP 519, graduated to product feature in Java 25) in `Dockerfile` and `applicationDefaultJvmArgs` to reduce 64-bit HotSpot object headers from 12 bytes to 8 bytes.
3. Emit native **Java Flight Recorder (JFR)** custom events (`com.jredis.CommandLatency` and `com.jredis.ActiveExpire`) using `jdk.jfr.Event` with zero overhead when recording is disabled.
4. Upgrade the Gradle wrapper to **Gradle 9.9.2** (Gradle 9.1.0+ is required for Java 25 JVM compatibility) and explicitly declare `org.junit.platform:junit-platform-launcher` in `testRuntimeOnly` (required by Gradle 9's stricter test classpath isolation).

## Consequences
+ Reduced per-key/per-object JVM heap overhead via JEP 519 without code changes.
+ Native JFR observability and full Java 25 LTS lifecycle support.
- Requires Gradle 9.1.0+ (9.9.2 configured) and `junit-platform-launcher` declared explicitly in `build.gradle`.
