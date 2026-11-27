# Benchmarks

> Fill this in with **your own measured numbers**. No placeholder value should be published as a result.

## Environment (record all)
- CPU / cores / RAM / OS:
- Java: `java -version`
- JVM flags: e.g. `-Xms2g -Xmx2g -XX:+UseCompactObjectHeaders -XX:+UseZGC` (Java 25 LTS)
- Redis/Valkey version compared:
- Client and server on same machine? (yes/no)

## Method
Warm up the JVM first (run a throwaway pass), then measure. Repeat 5 runs; report median.

```bash
redis-benchmark -p 6379 -t set,get,lpush,hset -n 1000000 -c 50 -P 1
redis-benchmark -p 6379 -t set,get,lpush,hset -n 1000000 -c 50 -P 16
```

## Results

| Test | Pipeline | JRedis ops/s | Redis ops/s | JRedis p99 | Redis p99 |
|---|---|---|---|---|---|
| SET | 1 | | | | |
| GET | 1 | | | | |
| SET | 16 | | | | |
| GET | 16 | | | | |

## Memory
Load 1M keys (`value` 100 bytes) and compare RSS and `INFO memory` between JRedis and Redis.

## Microbenchmarks
JMH for `RespParser` and `RespSerializer`, HdrHistogram for latency distribution.

## Interpretation
State plainly where JRedis is slower and why (JVM overhead, boxing, GC, per-object memory).
