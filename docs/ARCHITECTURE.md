# JRedis Architecture

Target: Java 25 LTS (tested and verified on Temurin 25.0.5 LTS + Gradle 9.9.2).
Scope: this document describes the **implemented design**.

## 1. Overview

JRedis is a Redis-compatible (RESP2 subset) in-memory server using only the JDK. One thread owns the `Selector`, all sockets, all data structures, and key expiry. Because one thread touches all state, commands are serialized and no locks are needed on the data model.

## 2. Goals and non-goals

**Goals:** readable code, correct RESP2 framing, correct single-thread semantics, measurable performance, honest documentation.
**Non-goals (for now):** clustering, Lua, modules, full Redis compatibility.

## 3. Component diagram

```
 TCP clients (redis-cli / SDKs)
          |
          v
 +----------------------------------------------+
 | Event loop thread (Selector, level-triggered)|
 |  OP_ACCEPT / OP_READ / OP_WRITE              |
 |  per-client: input buffer, output queue      |
 |  periodic cron every ~100 ms (see s.7)       |
 +----------------------+-----------------------+
                        v
 +----------------------------------------------+
 | RESP2 streaming parser (mark/reset framing)  |
 | + inline command fallback (strict limits)    |
 +----------------------+-----------------------+
                        v
 +----------------------------------------------+
 | Command table (O(1), case-insensitive)       |
 | arity + type (WRONGTYPE) checks              |
 +----------------------+-----------------------+
                        v
 +----------------------------------------------+
 | RedisDb                                      |
 |  main dict:   HashMap<ByteArrayWrapper,Obj>  |
 |  expire index: array-backed set (sampling)   |
 +----------------------------------------------+
```

There is **no separate expiration thread**. See s.7 and ADR-0001.

## 4. Network layer

- `Selector` in Java NIO is **level-triggered**: a channel stays ready while data is pending. (Edge-triggered is not available.)
- One thread handles accept, read, execute, write.
- **Pipelining:** all complete frames in the input buffer are executed in order; replies are appended to the client's output buffer and flushed with one write attempt.
- **Backpressure:** if a write is partial, register `OP_WRITE` and keep the remainder queued. Disable reading from a client whose output buffer exceeds `client-output-buffer-limit`, or close it.
- **Limits (configurable):** `maxclients`, idle timeout, max query buffer, max output buffer.
- Per-client read buffer is allocated per connection and sized to need; a fixed 64 KB DirectBuffer per client is a tuning choice to measure, not a given.

## 5. RESP2 parser

| Type | Prefix | Example |
|---|---|---|
| Simple string | `+` | `+OK\r\n` |
| Error | `-` | `-ERR unknown command\r\n` |
| Integer | `:` | `:1000\r\n` |
| Bulk string | `$` | `$6\r\nfoobar\r\n` (`$-1\r\n` = null) |
| Array | `*` | `*2\r\n$3\r\nfoo\r\n$3\r\nbar\r\n` |

**Fragmentation:** parser records `buf.position()`; if the frame is incomplete it restores the position and returns "need more data". It never consumes a partial frame.

**Hardening rules**
1. Bulk length: `0..maxBulkLen` (default 512 MB). Negative values other than `-1` are errors.
2. Multibulk count: capped (default 1,048,576).
3. Do not pre-allocate from an attacker-supplied length; allocate as bytes actually arrive.
4. Inline line length capped (default 64 KB).
5. **Protocol error => reply `-ERR Protocol error: <reason>` and close the connection.** The stream is desynchronized and cannot be trusted afterwards.
6. **Cross-protocol protection:** if an inline command starts with `POST` or contains `Host:`, close the connection (prevents HTTP/browser-to-Redis attacks).

## 6. Storage engine

| Redis type | Java structure | Notes |
|---|---|---|
| String | `byte[]` | binary-safe |
| List | `ArrayDeque<byte[]>` | O(1) at both ends; no O(1) index access |
| Hash | `HashMap<ByteArrayWrapper, byte[]>` | field names are binary, so not `String` |
| Set | `LinkedHashSet<ByteArrayWrapper>` | insertion-ordered |

- `ByteArrayWrapper` wraps `byte[]` with content-based `equals`/`hashCode` (hash cached). Raw `byte[]` cannot be a map/set key because Java arrays use identity hashing. See ADR-0002.
- No `ConcurrentHashMap`: single-thread ownership makes it unnecessary overhead.
- Wrong-type access returns `-WRONGTYPE Operation against a key holding the wrong kind of value`.
- `INCR`/`DECR`/`INCRBY` use `Math.addExact`; overflow returns `-ERR increment or decrement would overflow`.
- Empty List/Hash/Set is deleted automatically (Redis semantics).

## 7. Expiration

Runs **inside the event loop**, no extra thread.

**Passive (lazy):** every key access checks `expireAt <= now`; if expired, delete and treat as missing.

**Active:** the loop calls `selector.select(timeoutMs)` with a timeout so a cron tick runs about every 100 ms even when idle. Each tick:
1. Sample up to 20 keys from the **expire index** (an array-backed structure supporting O(1) random pick and O(1) swap-remove; a plain `HashMap` cannot do O(1) random sampling).
2. Delete the expired ones.
3. If more than 25% of the sample was expired, repeat, **but stop when the time budget is used** (default 25 ms of each 100 ms tick) so expiry cannot stall client traffic.

**Time:** read the clock once per command (cached `now`) so all checks inside one command agree.

## 8. Command matrix

| Category | Commands | Status |
|---|---|---|
| Server | PING, ECHO, QUIT, DBSIZE, FLUSHDB, INFO, CONFIG GET, SLOWLOG | ✅ |
| String | SET (EX/PX/EXAT/PXAT/KEEPTTL/NX/XX), GET, DEL, EXISTS, INCR, DECR, INCRBY, MSET, MGET | ✅ |
| Keys/TTL | EXPIRE, PEXPIRE, EXPIREAT, PEXPIREAT, TTL, PTTL, PERSIST, TYPE, KEYS | ✅ |
| List | LPUSH, RPUSH, LPOP, RPOP, LRANGE, LLEN | ✅ |
| Hash | HSET, HGET, HDEL, HEXISTS, HLEN, HMGET, HGETALL | ✅ |
| Set | SADD, SMEMBERS, SREM, SISMEMBER, SCARD | ✅ |
| Handshake | HELLO, CLIENT SETNAME/GETNAME/SETINFO, COMMAND, SELECT (validated 0-15) | ✅ |
| Auth | AUTH | 🔜 |
| Scan | SCAN, HSCAN, SSCAN | ✅ |
| Transactions | MULTI, EXEC, DISCARD | ✅ |
| Persistence / Observability | AOF (`always`/`everysec`/`no`), SLOWLOG, JFR events | ✅ |
| Other | BLPOP/BRPOP, sorted sets, pub/sub | 🔜 |

**Semantics notes**
- `DBSIZE` returns the number of keys in the main dict, **including expired keys not yet evicted** (same as Redis). It is O(1); an exact count of live keys would need an O(N) scan.
- `FLUSHDB` is O(N); it clears the main dict and the expire index.
- `HGETALL`, `SMEMBERS`, `LRANGE` on large values and `KEYS` are O(N) and block the loop. This is inherent to the single-thread model.

## 9. Security model

**Defenses by design**
- Memory-safe runtime: array accesses are bounds-checked. This removes the buffer-overflow class of bugs but **not** DoS, integer overflow, logic bugs or OOM.
- Strict parser limits and close-on-protocol-error (s.5).
- Serialized execution: commands never interleave, so no data races on the data model *as long as only the event-loop thread touches it* (this is why expiry must not run on another thread).

**Threats and mitigations**

| Threat | Status | Mitigation / plan |
|---|---|---|
| Network exposure | Default is `127.0.0.1` + protected mode | Refuse non-loopback clients unless `AUTH` is configured |
| No authentication | Open | `AUTH` with constant-time compare (`MessageDigest.isEqual`); later ACL users |
| Plaintext transport | Open | TLS via `SSLEngine` is a project of its own (handshake state machine, `NEED_TASK/NEED_WRAP/NEED_UNWRAP`, partial records); until then, use a tunnel or reverse proxy |
| Memory exhaustion | JVM heap only | `maxmemory` with per-object size estimate and sampled LRU/LFU (5 random keys), not a heap-% heuristic |
| Huge frames | Mitigated by s.5 limits | Verified with oversized & negative length tests |
| Too many / slow clients | Mitigated | `maxclients`, idle timeout, output buffer limit backpressure |
| Event-loop blocking by O(N) commands | Inherent | document; add SCAN family; optional slowlog |
| Cross-protocol (HTTP -> Redis) | Mitigated by s.5 rule 6 | Rejects `POST` and `Host:` routes |
| Dangerous admin commands | Open | disable/rename `FLUSHDB`, `CONFIG SET`, `DEBUG` by config |

## 10. Concurrency model, honestly

Why not thread-per-client or virtual threads? Redis semantics need serialized command execution. Virtual threads make blocking I/O cheap, but you would still need one executor/lock to serialize commands, so the event loop gives the same ordering with less machinery. Trade-off: one core is the throughput ceiling; multi-core scaling would need sharding or I/O threads (future work).

## 11. Testing

| Layer | What it covers |
|---|---|
| JUnit 5 unit tests | commands, parser, serializer, expiry, storage |
| Integration (TCP) | pipelining, QUIT, slow-reader backpressure, protocol errors |
| Python socket suite | end-to-end command behavior, handshake, cross-protocol security |
| Concurrency smoke test | 8 client threads x 20 requests |

Test counts: 84 JUnit 5 tests + 127 Python integration assertions = 211 total checks passed.

## 12. Known limitations

- Persistence is AOF-only (`--appendonly yes`); default mode is ephemeral in-memory (`--appendonly no`). No RDB snapshots yet.
- Only a subset of commands; unsupported commands return `-ERR unknown command`.
- Per-key memory overhead is higher than C Redis (object headers, wrappers). Measured numbers go in BENCHMARKS.md.
- Single core for command execution.
