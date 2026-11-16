# jredis: High-Performance Redis Server in Java 21 NIO

`jredis` is an in-memory, key-value data store implemented from scratch in modern **Java 21 LTS**, adhering to the official **Redis Serialization Protocol (RESP2)**. Built on a non-blocking `java.nio` event loop architecture, `jredis` delivers low-latency command execution, streaming packet parsing, pipelining, and passive/active key expiration.

---

## Architecture Overview

```
                      +---------------------------------------+
                      |         TCP Clients / redis-cli       |
                      +-------------------+-------------------+
                                          |
                                          v
                      +---------------------------------------+
                      |       Java 21 NIO Selector Loop       |
                      |   (ServerSocketChannel + OP_ACCEPT)   |
                      +-------------------+-------------------+
                                          |
                     +--------------------+--------------------+
                     |                                         |
                     v                                         v
        +-------------------------+               +-------------------------+
        |  ClientConnection (NIO) |               |  ClientConnection (NIO) |
        |  Non-blocking 64KB Buf  |               |  Non-blocking 64KB Buf  |
        +------------+------------+               +------------+------------+
                     |                                         |
                     +--------------------+--------------------+
                                          |
                                          v
                      +---------------------------------------+
                      |       RESP2 Protocol Engine           |
                      |   - Streaming Packet Parser           |
                      |   - Inline Command Adapter            |
                      |   - Zero-Copy RESP Serializer         |
                      +-------------------+-------------------+
                                          |
                                          v
                      +---------------------------------------+
                      |      Command Router & Dispatcher      |
                      +-------------------+-------------------+
                                          |
                     +--------------------+--------------------+
                     |                                         |
                     v                                         v
        +-------------------------+               +-------------------------+
        |   RedisDb (In-Memory)   | <............ |    ExpirationManager    |
        |  - String (byte[])      |    Active     | (Background Scheduled   |
        |  - List (Deque<byte[]>) |    Sweep      |     Sweep Thread)       |
        |  - Hash (Map<K, V>)     |   (100ms)     +-------------------------+
        |  - Set (LinkedHashSet)  |
        |  - Lazy Expiration      |
        +-------------------------+
```

### Core Design Principles

1. **Non-blocking Java 21 NIO Event Loop**:
   - Single-threaded event loop driven by `java.nio.channels.Selector` ensures deterministic, sequential execution with zero race conditions on data store state (matching Redis single-threaded execution semantics).
   - Non-blocking socket channel reads with automatic buffer compaction and dynamic expansion.
   - Pipelined response batching: responses for commands received in the same network buffer are batched and written together, reducing system calls and TCP packet overhead.
2. **Streaming RESP2 Protocol Engine**:
   - State-preserving streaming parser handles packet fragmentation across network frames.
   - Dual-mode parser supports standard RESP2 arrays and raw inline commands (e.g. from `telnet`, `nc`, or HTTP health checks).
3. **Dual-Tier Key Expiration Engine**:
   - **Passive (Lazy) Expiration**: Keys with expired TTLs are evaluated and evicted immediately upon access in `get()` or lookup calls.
   - **Active (Periodic) Expiration**: A dedicated daemon thread (`ExpirationManager`) sweeps random samples of keys with TTL every 100ms. If >25% of sampled keys are expired, it repeats the sweep up to 10 iterations per tick.

---

## Supported RESP2 Protocol Specification

| Type | Prefix | Example Raw Byte Sequence | Description |
|---|---|---|---|
| **Simple String** | `+` | `+OK\r\n`, `+PONG\r\n` | Single-line ASCII responses |
| **Error** | `-` | `-ERR unknown command\r\n` | Formatted error messages |
| **Integer** | `:` | `:1000\r\n`, `:0\r\n`, `:-42\r\n` | 64-bit signed base-10 integers |
| **Bulk String** | `$` | `$6\r\nfoobar\r\n`, `$-1\r\n` (null) | Binary-safe strings with length prefix |
| **Array** | `*` | `*2\r\n$3\r\nfoo\r\n$3\r\nbar\r\n` | Composite list of RESP values |

---

## Supported Commands

### 1. Server & Utility Commands
| Command | Syntax | Description |
|---|---|---|
| `PING` | `PING [message]` | Tests connection health. Returns `+PONG` or echoed bulk string. |
| `ECHO` | `ECHO <message>` | Echoes back the supplied string as a bulk string. |
| `QUIT` | `QUIT` | Sends `+OK` and gracefully closes client socket. |
| `COMMAND` | `COMMAND [DOCS]` | Handshake endpoint for Redis clients (`redis-cli`, Jedis). |
| `INFO` | `INFO [section]` | Returns server metadata (uptime, connected clients, keyspace stats). |
| `DBSIZE` | `DBSIZE` | Returns count of non-expired keys in current database. |
| `FLUSHDB` | `FLUSHDB` | Atomically deletes all keys in the database. |
| `CONFIG GET` | `CONFIG GET <parameter>` | Retrieves server configuration (`port`, `maxclients`, `*`). |

### 2. Strings
| Command | Syntax | Description |
|---|---|---|
| `SET` | `SET key val [EX sec] [PX ms] [NX\|XX]` | Sets string value with optional expiration and existence conditions. |
| `GET` | `GET key` | Retrieves string value, or null bulk string if non-existent or expired. |
| `DEL` | `DEL key [key...]` | Deletes one or more keys. Returns count of deleted keys. |
| `EXISTS` | `EXISTS key [key...]` | Returns count of specified keys that exist and are not expired. |
| `INCR` | `INCR key` | Increments integer string value by 1. |
| `DECR` | `DECR key` | Decrements integer string value by 1. |
| `INCRBY` | `INCRBY key delta` | Increments integer string value by signed 64-bit delta. |
| `MGET` | `MGET key [key...]` | Returns array of bulk strings for specified keys. |
| `MSET` | `MSET key val [key val...]` | Sets multiple key-value pairs atomically. |

### 3. TTL & Expiration
| Command | Syntax | Description |
|---|---|---|
| `EXPIRE` | `EXPIRE key seconds` | Sets timeout in seconds. Returns `:1` if set, `:0` if missing. |
| `PEXPIRE` | `PEXPIRE key milliseconds` | Sets timeout in milliseconds. Returns `:1` if set, `:0` if missing. |
| `TTL` | `TTL key` | Returns remaining TTL in seconds (`-2` if missing, `-1` if persistent). |
| `PTTL` | `PTTL key` | Returns remaining TTL in milliseconds (`-2` if missing, `-1` if persistent). |
| `PERSIST` | `PERSIST key` | Removes expiration timeout from key. |
| `TYPE` | `TYPE key` | Returns string representation of object type (`string`, `list`, `hash`, `set`, `none`). |

### 4. Lists
| Command | Syntax | Description |
|---|---|---|
| `LPUSH` | `LPUSH key val [val...]` | Prepends one or more elements to list head. |
| `RPUSH` | `RPUSH key val [val...]` | Appends one or more elements to list tail. |
| `LPOP` | `LPOP key [count]` | Removes and returns first element (or array of elements if count provided). |
| `RPOP` | `RPOP key [count]` | Removes and returns last element (or array of elements if count provided). |
| `LRANGE` | `LRANGE key start stop` | Returns slice of list between zero-based (or negative) indices. |
| `LLEN` | `LLEN key` | Returns length of list. |

### 5. Hashes
| Command | Syntax | Description |
|---|---|---|
| `HSET` | `HSET key field val [field val...]` | Sets field-value pairs in hash. Returns count of new fields added. |
| `HGET` | `HGET key field` | Gets value of field in hash. |
| `HDEL` | `HDEL key field [field...]` | Removes fields from hash. Cleans up empty hash keys. |
| `HGETALL` | `HGETALL key` | Returns all field-value pairs in hash as an array. |
| `HEXISTS` | `HEXISTS key field` | Checks if field exists in hash (`:1` or `:0`). |
| `HLEN` | `HLEN key` | Returns number of fields in hash. |
| `HMGET` | `HMGET key field [field...]` | Retrieves multiple hash fields in single query. |

### 6. Sets
| Command | Syntax | Description |
|---|---|---|
| `SADD` | `SADD key member [member...]` | Adds members to unordered unique set. Returns count of added members. |
| `SMEMBERS` | `SMEMBERS key` | Returns all members of the set as an array. |
| `SREM` | `SREM key member [member...]` | Removes members from set. Cleans up empty set keys. |
| `SISMEMBER` | `SISMEMBER key member` | Returns `:1` if member exists in set, `:0` otherwise. |
| `SCARD` | `SCARD key` | Returns cardinality (member count) of set. |

---

## Quickstart Guide

### Prerequisites
- **Java 21 LTS** (`java` and `javac` verified on PATH)
- **Python 3.8+** (for end-to-end integration test runner)

### Build
Using the standard Gradle wrapper:
```powershell
.\gradlew.bat assemble
```
Or using the automated PowerShell build script:
```powershell
.\scripts\build.ps1
```

### Run Server
Start `jredis` on the default port `6379`:
```powershell
.\gradlew.bat run
```
Or with custom arguments:
```powershell
.\scripts\run.ps1 -Port 6379 -HostAddress "0.0.0.0"
```

### Connect via redis-cli
You can connect directly with standard `redis-cli`:
```bash
redis-cli -p 6379
127.0.0.1:6379> PING
PONG
127.0.0.1:6379> SET user:1 "Alice" EX 60
OK
127.0.0.1:6379> GET user:1
"Alice"
127.0.0.1:6379> TTL user:1
(integer) 58
```

---

## Verification & Testing

### 1. JUnit 5 Test Suite
The repository includes comprehensive unit and integration test suites covering protocol parsing, storage structures, command logic, concurrent socket clients, and pipelining:
```powershell
.\gradlew.bat test
```
*Result: 37/37 Tests Passed.*

### 2. End-to-End Integration Suite (Python)
Spins up the server on an isolated port (`6399`), executes raw TCP socket bytes against every command family, and asserts exact byte-level protocol conformance:
```powershell
python tests/integration_test.py
```
*Result: 66/66 Integration Assertions Passed.*

### 3. Run All Tests
Execute the master automated test script:
```powershell
.\scripts\test.ps1
```
