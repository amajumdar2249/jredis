# JRedis

[![CI](https://github.com/amajumdar2249/jredis/actions/workflows/ci.yml/badge.svg)](https://github.com/amajumdar2249/jredis/actions)
![Java 25](https://img.shields.io/badge/Java-25%20LTS-orange)
![Gradle 9.9.2](https://img.shields.io/badge/Gradle-9.9.2-02303A)
![License](https://img.shields.io/badge/license-MIT-blue)

An independent, **zero-dependency** implementation of a Redis-compatible server in **Java 25 LTS**, built on `java.nio` (Selector + non-blocking `SocketChannel`) with a single-threaded event loop, streaming RESP2 parser, transactions, cursor scanning, JFR observability, and optional Append-Only File (AOF) persistence.

> **Status:** educational / portfolio project. RESP2-compatible **subset** (54 commands). Not a drop-in replacement for Redis or Valkey. Do not expose to untrusted networks.

## Why this project exists

To understand, by building it, how an in-memory database works: non-blocking I/O, gathering socket writes, protocol framing over a byte stream, expiry algorithms, crash recovery via AOF, and the trade-offs of a single-threaded execution model.

## Architecture

```mermaid
flowchart LR
    Clients[TCP Clients] -->|RESP2 / Inline| Loop[Single-Threaded NIO Selector Loop]
    Loop --> Parser[Streaming RespParser]
    Parser --> Registry[CommandRegistry & Tx Queue]
    Registry --> Store[(RedisDb + ExpireIndex / KeyIndex)]
    Registry -->|Relative TTL -> PEXPIREAT| AOF[AofManager FileChannel]
    Registry -->|Latency & Cron| Obs[SlowLog & Java 25 JFR]
```

## Features

- **Single-threaded NIO event loop** (level-triggered `Selector`), commands execute serially without locks
- **Java 25 LTS optimizations**: Compact Object Headers (`-XX:+UseCompactObjectHeaders`, JEP 519) and zero-overhead Java Flight Recorder events (`com.jredis.CommandLatency`, `com.jredis.ActiveExpire`)
- **Zero-copy gathering writes** (`SocketChannel.write(ByteBuffer[], int, int)`) and automatic read-buffer shrinking
- **Streaming RESP2 parser** with split-packet framing, strict `string2ll` integer parsing, and cross-protocol HTTP attack protection
- **Data types & commands** (54 commands; see [docs/COMMANDS.md](docs/COMMANDS.md)): Strings (`SET EX/PX/EXAT/PXAT/KEEPTTL/NX/XX`, `INCR`/`DECR`/`INCRBY`, `MGET`/`MSET`), Lists, Hashes, Sets, Keys (`EXPIRE`/`PEXPIRE`/`EXPIREAT`/`PEXPIREAT`, safe iterative `KEYS`), and cursor pagination (`SCAN`, `HSCAN`, `SSCAN`)
- **Transactions**: `MULTI`, `EXEC`, `DISCARD` with queue-time arity checks (`EXECABORT`) and atomic event-loop execution
- **Optional AOF persistence** (`--appendonly yes`, `--appendfsync always|everysec|no`) with relative-to-`PEXPIREAT` rewriting and truncated tail recovery
- **Observability**: `SLOWLOG GET|LEN|RESET` and `INFO` metrics (`keyspace_hits`, `keyspace_misses`, `instantaneous_ops_per_sec`)
- **Zero runtime dependencies** (JDK 25 only)

## Quickstart

```bash
./gradlew test        # unit + integration tests (96 JUnit 5 tests)
python tests/integration_test.py # E2E socket tests (129 assertions)
./gradlew run         # starts on 127.0.0.1:6379
./gradlew generateCommandDocs    # regenerates docs/COMMANDS.md
```

Enable AOF persistence:

```bash
./gradlew jar
java -XX:+UseCompactObjectHeaders -jar build/libs/jredis.jar --appendonly yes --appendfsync everysec
```

Docker:

```bash
docker build -t jredis .
docker run --rm -p 127.0.0.1:6379:6379 jredis
```

## Not supported yet

RDB snapshots, sorted sets, pub/sub, blocking list ops (`BLPOP`/`BRPOP`), replication, TLS, ACL/`AUTH`, RESP3.
See [ROADMAP.md](ROADMAP.md). **In default in-memory mode (`--appendonly no`), all data is lost on restart.**

## Performance

See [docs/BENCHMARKS.md](docs/BENCHMARKS.md) for methodology and template versus real Redis/Valkey.
No performance claim is made without a reproducible benchmark.

## Documentation

- [Command Reference (Auto-generated)](docs/COMMANDS.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Decision records (ADRs)](docs/adr/)
- [Checklist](CODE_FIX_CHECKLIST.md)
- [Security policy](SECURITY.md)
- [Roadmap](ROADMAP.md)

## Naming note

"Redis" is a trademark of Redis Ltd. This project is independent and not affiliated with or endorsed by Redis Ltd., the Valkey project, or the Linux Foundation.

## License

MIT, see `LICENSE`.
