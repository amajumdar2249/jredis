# ADR-0001: Single-threaded event loop, expiry inside the loop

**Status:** Accepted

## Context
Redis semantics require commands to appear serialized. The original design also used a separate expiration thread, which mutates the database concurrently and contradicts the no-locks claim.

## Decision
One thread owns the Selector, sockets, data and expiry. Active expiry runs as a periodic tick inside the loop (`select(timeout)`), time-boxed.

## Alternatives
- Thread-per-client: high memory and context switching, needs locks.
- Virtual threads: cheap blocking I/O, but commands still need serialization.
- Expiry thread + locks: adds contention and complexity to every command.

## Consequences
+ No locks on the data model, deterministic ordering.
- One core is the throughput ceiling; O(N) commands block everyone.
