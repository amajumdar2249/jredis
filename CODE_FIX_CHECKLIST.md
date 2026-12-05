# JRedis Master Architectural & Code Fix Checklist
> Comprehensive Engineering Roadmap & Audit Baseline | Java 25 LTS NIO Redis Server
> Last Updated: November 27, 2026

---

## 1. Environment, Windows & Repository Hygiene
- [x] **File Locking & OneDrive Protection**: Advise moving repo out of OneDrive (`C:\dev\jredis`) to prevent `.git` / `build/` file locks and corruption.
- [x] **Git Attributes & Line Endings**: Create `.gitattributes` with `* text=auto eol=lf`, `*.bat text eol=crlf`, and `gradlew text eol=lf`.
- [x] **Gradle Wrapper Linux Permissions**: Set execute bit in Git index (`git update-index --chmod=+x gradlew`, mode `100755`) so Linux CI never fails with *Permission denied*.
- [x] **Git Ignore Baseline**: Exclude `.gradle/`, `build/`, `.idea/`, `bin/`, `out/`, `*.class`, `*.log`, and test coverage directories.
- [x] **Fixed Executable JAR Output**: Configure `jar { archiveFileName = 'jredis.jar'; manifest { attributes 'Main-Class': 'com.jredis.Main' } }` in `build.gradle` so Docker and scripts reference a deterministic JAR.
- [x] **License & Header Hygiene**: MIT License configured; removed local paths (`C:\Users\...`) and proprietary footers from all public documentation.

---

## 2. Docker & Container Production Networking
- [x] **Container Bind & Protected Mode Defaults**:
  - Container binds `0.0.0.0` (not `127.0.0.1`) so loopback Docker port-mapping (`-p 127.0.0.1:6379:6379`) works out of the box without exposing host network interfaces.
  - Set `--protected-mode no` default for Docker runtime.
- [x] **Multi-Stage Secure Dockerfile & Context Hygiene**:
  - Stage 1: `eclipse-temurin:25-jdk-noble` builds fixed `jredis.jar` using Gradle 9.9.2.
  - Stage 2: `eclipse-temurin:25-jre-noble` minimal runtime image with `-XX:+UseCompactObjectHeaders` (JEP 519).
  - Dedicated non-root user and group (`UID 10001`, `jredis:jredis`).
  - `.dockerignore` excludes `.git/`, `.gradle/`, `build/`, IDE files, and AOF/log artifacts.

---

## 3. GitHub Actions CI/CD Pipeline
- [x] **Multi-Job Matrix (Java 25 LTS)**:
  - **Job 1 (Unit & Integration)**: Java 25 Temurin (`actions/setup-java@v5`, `gradle/actions/setup-gradle@v6`) + `./gradlew test jar --no-daemon`.
  - **Job 2 (E2E Integration)**: Background server launch + Python 3.12 socket test suite (`tests/integration_test.py`).
  - **Job 3 (Docker Build & Verify)**: `docker build` + container run health verification.
- [ ] **SDK Compatibility Matrix (Future Tier)**:
  - Dockerized smoke tests running real client libraries: `redis-py` (Python), `ioredis` (Node.js), `go-redis` (Go), `Jedis` / `Lettuce` (Java).

---

## 4. Single-Threaded Event Loop & System Reliability
- [x] **Selector Loop Starvation Elimination**: Sequential non-exclusive `handleRead()` followed by `handleWrite()` in the same turn.
- [x] **Isolated Client Exceptions**: Wrap each channel's read/write in `try/catch (CancelledKeyException | IOException)` so one dead socket never crashes or skips other clients in `selectedKeys`.
- [x] **Bulletproof Command Handler Safety**: Wrap `handler.handle(...)` in `catch (Throwable t)` returning `-ERR` so no runtime error kills the event loop.
- [x] **Precise Clock Virtualization**:
  - Cache `now = System.currentTimeMillis()` once per command; clear in `finally` block.
  - Use monotonic `System.nanoTime()` for event-loop cron scheduling and active-expiry time budgeting (25 ms) to protect against NTP wall-clock drift.
- [x] **In-Loop Active Expiration & O(1) Expire Index**:
  - Random sampling with swap-remove eviction algorithm.
  - Time-boxed to at most 25ms per cron tick.
- [x] **QUIT Command Flushing**:
  - Buffer `+OK\r\n` and flush through `OP_WRITE` queue before socket closure.
- [x] **Graceful Shutdown Hook**:
  - `Runtime.getRuntime().addShutdownHook(...)` wakes up selector, flushes pending buffers, closes AOF, and closes channels cleanly.
- [x] **Direct Buffer Memory Safeguard**:
  - Zero `ByteBuffer.allocateDirect(...)` allocations; uses heap `ByteBuffer`s and shrinks oversized client read buffers back to 64KB once drained.

---

## 5. Security & DOS Hardening
- [x] **Cross-Protocol HTTP Smuggling Protection**:
  - Case-insensitive, trimmed check for `POST ` and `Host:` headers; drops connection on detection.
- [x] **Integer Overflow Protection**:
  - Use `Math.multiplyExact` and `Math.addExact` across `EXPIRE`, `PEXPIRE`, `EXPIREAT`, `INCR`, `INCRBY`.
- [x] **Hash Collision DoS Protection**:
  - `ByteArrayWrapper` implements `Comparable<ByteArrayWrapper>` with content-based `Arrays.compare()` to allow Java `HashMap` to treeify bins into O(log n) Red-Black trees under hash collision attacks.
- [x] **Query Buffer Expansion Ceiling**:
  - Cap query buffer reallocation at `maxBulkLength + 1MB` (1GB max ceiling).
- [x] **Safe Iterative Glob Pattern Matcher**:
  - `GlobMatcher` implements O(1)-space iterative glob matching (`*`, `?`, `[abc]`, `[a-z]`, `[^a]`, `\x`) with a bounded step ceiling (`KEYS`, `SCAN`, `HSCAN`, `SSCAN`), immune to ReDoS and stack overflow.
- [x] **Log Injection Defense**:
  - Uses `System.Logger` and `LogSanitizer.sanitize(...)` to strip CR/LF, ANSI escapes, and control characters from untrusted client/path strings before logging.

---

## 6. Command Semantics & Redis Compatibility
- [x] **Standard Arity Error Message**:
  - Return exact string `ERR wrong number of arguments for '<cmd>' command`.
- [x] **LPUSH / RPUSH Ordering**:
  - `LPUSH mylist a b c` correctly yields `c b a` in head order.
- [x] **SET Option Semantics**:
  - Syntax error on conflicting `NX` + `XX` or duplicate expiry modes (`EX`, `PX`, `EXAT`, `PXAT`, `KEEPTTL`).
  - Error on `EX 0` or negative expiry.
- [x] **EXPIRE Negative Values & Absolute Expiry**:
  - Negative/zero relative TTL deletes the key immediately and returns 1; missing key returns 0.
  - Added `EXPIREAT` and `PEXPIREAT` commands.
- [x] **Modern Client Handshake**:
  - `HELLO 2` / `HELLO 3` fallback.
  - `CLIENT SETNAME`, `CLIENT GETNAME`, `CLIENT SETINFO`.
  - `COMMAND` and `COMMAND DOCS`.
  - `SELECT 0` through `SELECT 15`.
- [x] **Structured INFO Command**:
  - Sections `# Server`, `# Clients`, `# Stats`, `# Keyspace` with `redis_version:7.2.0-jredis`, live `connected_clients`, `keyspace_hits`, `keyspace_misses`, and `instantaneous_ops_per_sec` / `ops_per_sec`.
- [x] **Strict Integer Parsing (Redis `string2ll`)**:
  - `RedisNumbers.parseStrictLong` / `parseStrictInt` reject leading `+`, whitespace (`" 1"`), leading zeros (`"01"`, `"-0"`), decimals (`"1.0"`), non-ASCII digits, and trailing noise across RESP and command integer arguments.
- [x] **Transactions (`MULTI`, `EXEC`, `DISCARD`)**:
  - Per-connection command queueing with queue-time arity/unknown-command validation (`EXECABORT`), nested `MULTI` rejection, and atomic batch execution in the event loop.
- [x] **Cursor-Based Iteration (`SCAN`, `HSCAN`, `SSCAN`)**:
  - O(COUNT) stateless cursor pagination via array-backed `KeyIndex` with `MATCH`, `COUNT`, and `TYPE` filtering.

---

## 7. Advanced Standout Upgrades (Portfolio & Technical Edge)
- [x] **Append-Only File (AOF) Persistence**:
  - `AofManager` writes mutating commands to AOF (`--appendonly yes`) with configurable `fsync` policies (`always`, `everysec`, `no`).
  - Rewrites relative expirations (`EXPIRE`, `PEXPIRE`, `SET EX/PX`) to absolute `PEXPIREAT` timestamps during persistence logging.
  - Safe startup recovery truncating partial or corrupt AOF tails via `FileChannel.truncate`.
- [x] **Java Flight Recorder (JFR) Custom Events**:
  - `@Name("com.jredis.CommandLatency")` and `@Name("com.jredis.ActiveExpire")` for zero-overhead native profiling on Java 25.
- [x] **Observability & Latency Tracking**:
  - `SLOWLOG GET [count]`, `SLOWLOG LEN`, `SLOWLOG RESET`.
  - Enhanced metrics in `INFO`: `keyspace_hits`, `keyspace_misses`, `instantaneous_ops_per_sec`, `ops_per_sec`.
- [x] **Zero-Copy Byte Gathering Writes**:
  - `ClientConnection.flushWrites()` uses `SocketChannel.write(ByteBuffer[], int, int)` when multiple outbound buffers are queued.
- [x] **Auto-Generated Command Reference Docs**:
  - `./gradlew generateCommandDocs` (`CommandDocsGenerator`) parses `CommandRegistry` metadata and produces `docs/COMMANDS.md`.

---

## 8. Portfolio & Release Hygiene
- [x] Architecture Mermaid diagram in README / docs.
- [ ] Demo terminal recording (asciinema / GIF) at the top of README.
- [x] Architecture Decision Records (ADRs) in `docs/adr/`:
  - `0001-single-threaded-event-loop.md`
  - `0002-bytearraywrapper-keys.md`
  - `0003-aof-persistence-vs-jvm-cow-limitations.md`
  - `0004-java-25-upgrade-and-compact-headers.md`
- [ ] Release Tag `v1.0.0` with downloadable JAR artifact on GitHub Releases.
