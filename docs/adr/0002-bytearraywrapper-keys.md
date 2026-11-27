# ADR-0002: ByteArrayWrapper for binary keys

**Status:** Accepted

## Context
Redis keys, hash fields and set members are binary-safe. Java `byte[]` uses identity `equals`/`hashCode`, and `String` would corrupt arbitrary bytes.

## Decision
Use `ByteArrayWrapper` (content-based equals, cached hashCode) as the key type for the main dict, hash fields and set members. Values stay `byte[]`.

## Consequences
+ Correct binary-safe semantics.
- One extra object per key (memory overhead), measured in BENCHMARKS.md.
