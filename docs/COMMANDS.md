# JRedis Supported Commands Reference

> Auto-generated from `com.jredis.commands.CommandRegistry` metadata.
> Total registered commands: **54**

## Server Commands

| Command | Syntax | Type | Summary |
| :--- | :--- | :--- | :--- |
| `PING` | `PING [message]` | Read / Control | Test server connectivity and round-trip latency. |
| `ECHO` | `ECHO message` | Read / Control | Echo the given message back to the client. |
| `QUIT` | `QUIT` | Read / Control | Flush pending replies and close the client connection. |
| `COMMAND` | `COMMAND [DOCS]` | Read / Control | Client handshake command metadata stub. |
| `HELLO` | `HELLO [protover]` | Read / Control | Negotiate RESP2 protocol handshake. |
| `CLIENT` | `CLIENT SETNAME\|GETNAME\|SETINFO ...` | Read / Control | Inspect or set client connection metadata. |
| `SELECT` | `SELECT index` | Read / Control | Select logical database index (0-15). |
| `INFO` | `INFO [section]` | Read / Control | Return server, client, stats, and keyspace metrics. |
| `DBSIZE` | `DBSIZE` | Read / Control | Return total number of keys in O(1). |
| `FLUSHDB` | `FLUSHDB` | Write | Remove all keys from the active database. |
| `CONFIG` | `CONFIG GET parameter` | Read / Control | Read runtime configuration parameters. |
| `SLOWLOG` | `SLOWLOG GET [count] \| LEN \| RESET` | Read / Control | Inspect or reset slow command execution log. |

## Transactions Commands

| Command | Syntax | Type | Summary |
| :--- | :--- | :--- | :--- |
| `MULTI` | `MULTI` | Read / Control | Mark the start of a transaction block. |
| `EXEC` | `EXEC` | Read / Control | Execute all queued commands atomically in a transaction. |
| `DISCARD` | `DISCARD` | Read / Control | Discard all queued commands in the active transaction. |

## String Commands

| Command | Syntax | Type | Summary |
| :--- | :--- | :--- | :--- |
| `SET` | `SET key value [EX sec \| PX ms \| EXAT ts \| PXAT ts \| KEEPTTL] [NX \| XX]` | Write | Set a string key with optional TTL and existence flags. |
| `GET` | `GET key` | Read / Control | Get the string value of a key. |
| `DEL` | `DEL key [key ...]` | Write | Delete one or more keys. |
| `EXISTS` | `EXISTS key [key ...]` | Read / Control | Count how many specified keys exist. |
| `INCR` | `INCR key` | Write | Increment integer string value by 1. |
| `DECR` | `DECR key` | Write | Decrement integer string value by 1. |
| `INCRBY` | `INCRBY key increment` | Write | Increment integer string value by signed 64-bit delta. |
| `MGET` | `MGET key [key ...]` | Read / Control | Get values of multiple keys atomically. |
| `MSET` | `MSET key value [key value ...]` | Write | Set multiple key-value pairs atomically. |

## Keyspace Commands

| Command | Syntax | Type | Summary |
| :--- | :--- | :--- | :--- |
| `EXPIRE` | `EXPIRE key seconds` | Write | Set relative expiration in seconds. |
| `PEXPIRE` | `PEXPIRE key milliseconds` | Write | Set relative expiration in milliseconds. |
| `EXPIREAT` | `EXPIREAT key unix-time-seconds` | Write | Set absolute expiration in Unix seconds. |
| `PEXPIREAT` | `PEXPIREAT key unix-time-milliseconds` | Write | Set absolute expiration in Unix milliseconds. |
| `TTL` | `TTL key` | Read / Control | Get remaining time to live in seconds. |
| `PTTL` | `PTTL key` | Read / Control | Get remaining time to live in milliseconds. |
| `PERSIST` | `PERSIST key` | Write | Remove existing expiration from a key. |
| `TYPE` | `TYPE key` | Read / Control | Return the data type stored at key. |
| `KEYS` | `KEYS pattern` | Read / Control | Find all keys matching a safe iterative glob pattern. |
| `SCAN` | `SCAN cursor [MATCH pattern] [COUNT count] [TYPE type]` | Read / Control | Incrementally iterate keys using stateless cursor pagination. |

## List Commands

| Command | Syntax | Type | Summary |
| :--- | :--- | :--- | :--- |
| `LPUSH` | `LPUSH key element [element ...]` | Write | Prepend one or multiple elements to a list. |
| `RPUSH` | `RPUSH key element [element ...]` | Write | Append one or multiple elements to a list. |
| `LPOP` | `LPOP key [count]` | Write | Remove and return elements from the head of a list. |
| `RPOP` | `RPOP key [count]` | Write | Remove and return elements from the tail of a list. |
| `LRANGE` | `LRANGE key start stop` | Read / Control | Return a slice of elements from a list. |
| `LLEN` | `LLEN key` | Read / Control | Return the length of a list. |

## Hash Commands

| Command | Syntax | Type | Summary |
| :--- | :--- | :--- | :--- |
| `HSET` | `HSET key field value [field value ...]` | Write | Set field-value pairs in a hash. |
| `HGET` | `HGET key field` | Read / Control | Get the value of a hash field. |
| `HDEL` | `HDEL key field [field ...]` | Write | Delete one or more hash fields. |
| `HGETALL` | `HGETALL key` | Read / Control | Get all fields and values in a hash. |
| `HEXISTS` | `HEXISTS key field` | Read / Control | Determine whether a hash field exists. |
| `HLEN` | `HLEN key` | Read / Control | Return the number of fields in a hash. |
| `HMGET` | `HMGET key field [field ...]` | Read / Control | Get values of multiple hash fields. |
| `HSCAN` | `HSCAN key cursor [MATCH pattern] [COUNT count]` | Read / Control | Incrementally iterate fields and values of a hash. |

## Set Commands

| Command | Syntax | Type | Summary |
| :--- | :--- | :--- | :--- |
| `SADD` | `SADD key member [member ...]` | Write | Add one or more members to a set. |
| `SMEMBERS` | `SMEMBERS key` | Read / Control | Return all members of a set. |
| `SREM` | `SREM key member [member ...]` | Write | Remove one or more members from a set. |
| `SISMEMBER` | `SISMEMBER key member` | Read / Control | Check whether a member belongs to a set. |
| `SCARD` | `SCARD key` | Read / Control | Return the cardinality (size) of a set. |
| `SSCAN` | `SSCAN key cursor [MATCH pattern] [COUNT count]` | Read / Control | Incrementally iterate members of a set. |

