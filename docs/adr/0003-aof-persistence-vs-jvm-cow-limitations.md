# ADR-0003: Append-Only File (AOF) Persistence and JVM Copy-on-Write Trade-offs

**Status:** Accepted

## Context
C Redis implements `BGSAVE` (RDB snapshots) and `BGREWRITEAOF` by calling POSIX `fork()`, relying on OS virtual memory copy-on-write (CoW) so a child process can serialize a point-in-time memory snapshot while the parent continues serving mutations on the event loop.

The JVM cannot safely `fork()` after multi-threaded runtime initialization (GC threads, JIT compiler threads, selector, signal handlers). A `fork()` inside a JVM process risks deadlocks on allocator/JVM locks held by non-forking threads and lacks an equivalent in-process CoW heap snapshot primitive.

## Decision
Implement Append-Only File (`AOF`) persistence (`com.jredis.persistence.AofManager`) using `java.nio.channels.FileChannel` with:
1. Configurable `fsync` policies (`always`, `everysec`, `no`), where `everysec` runs on monotonic `System.nanoTime()` intervals inside `serverCron`.
2. Relative expiration rewriting: `EXPIRE`, `PEXPIRE`, and `SET ... EX/PX` are persisted as absolute `PEXPIREAT` timestamps so keys do not reset or resurrect with extended TTLs on replay.
3. Startup replay via `RespParser` with truncated/corrupt tail detection and safe `FileChannel.truncate(lastValidOffset)` recovery.

## Alternatives
- **Lock-the-world JVM snapshot (stop-the-world serialization):** Stalls the single-threaded event loop for O(N) duration on large datasets.
- **External helper process via IPC:** Adds process orchestration complexity beyond zero-dependency scope.
- **ConcurrentHashMap + background snapshot thread:** Breaks single-threaded lock-free design and incurs synchronization cost on every command.

## Consequences
+ Zero-dependency crash durability with deterministic replay semantics and bounded recovery on partial writes.
+ Preserves single-threaded lock-free execution in `RedisDb`.
- AOF log grows monotonically until future online compaction / rewrite is added.
