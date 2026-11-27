# Roadmap

## P0, credibility & Java 25 LTS Upgrade (Completed)
- [x] Upgrade build, toolchain, CI, and Dockerfile to Java 25 LTS + Gradle 9.9.2 + Compact Object Headers (JEP 519)
- [x] Single-threaded event loop with monotonic `System.nanoTime()` in-loop active expiration
- [x] ByteArrayWrapper for binary-safe keys and collections
- [x] Strict RESP parser hardening, strict `string2ll` integer parsing, safe iterative glob matcher, and log sanitization
- [x] Zero-copy gathering writes (`SocketChannel.write(ByteBuffer[])`) and read-buffer shrinking safeguard
- [x] CI, Dockerfile, updated JUnit 5 & Python E2E test suites

## P1, Redis-like behavior (Core Complete)
- [x] WRONGTYPE checks across all commands
- [x] TYPE, EXPIREAT, PEXPIREAT, KEYS commands wired and tested
- [x] SELECT 0-15, HELLO, CLIENT handshake support
- [x] SCAN / HSCAN / SSCAN stateless cursor pagination
- [x] MULTI / EXEC / DISCARD transactions with `EXECABORT`
- [x] AOF persistence (`always`, `everysec`, `no`) with `PEXPIREAT` rewrite and truncated-tail recovery
- [x] SLOWLOG (`GET`, `LEN`, `RESET`), `INFO` hit/miss/ops metrics, and JFR custom events
- [x] SET options (`EX`, `PX`, `EXAT`, `PXAT`, `KEEPTTL`, `NX`, `XX`)
- [ ] AUTH (constant-time password verification)
- [ ] BLPOP / BRPOP (blocked-client queue in the loop)
- [ ] Sorted sets (HashMap + skip list)
- [ ] maxmemory + sampled LRU
- [ ] Pub/Sub, APPEND, STRLEN, HINCRBY, RENAME

## P2, standout
- [x] Auto-generated command documentation (`docs/COMMANDS.md` via `./gradlew generateCommandDocs`)
- [ ] RDB-style snapshot, basic REPLICAOF
- [ ] TLS (SSLEngine), ACL, Streams, RESP3
- [ ] Differential tests vs real Redis/Valkey
- [ ] Fuzzing (Jazzer) and property-based tests (jqwik)
- [ ] sealed interface + records for RESP types, pattern-matching switch for dispatch
