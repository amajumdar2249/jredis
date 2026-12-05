"""
jredis End-to-End Integration Test Runner
Spins up the Java jredis server, executes byte-level RESP protocol commands across
all command families, and asserts strict Redis protocol conformance.
"""

import os
import re
import socket
import subprocess
import time
import sys
import threading
from pathlib import Path

TEST_PORT = 6399
HOST = "127.0.0.1"


class RedisClient:
    def __init__(self, host=HOST, port=TEST_PORT):
        self.host = host
        self.port = port
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.settimeout(5.0)
        self.sock.connect((self.host, self.port))
        self.file = self.sock.makefile("rb")

    def send_raw(self, data: bytes):
        self.sock.sendall(data)

    def read_line(self) -> bytes:
        line = self.file.readline()
        if not line:
            raise EOFError("Connection closed by server")
        return line

    def read_resp(self):
        line = self.read_line()
        prefix = chr(line[0])
        payload = line[1:-2]  # strip prefix and \r\n

        if prefix == "+":
            return ("simple_string", payload.decode("utf-8"))
        elif prefix == "-":
            return ("error", payload.decode("utf-8"))
        elif prefix == ":":
            return ("integer", int(payload))
        elif prefix == "$":
            length = int(payload)
            if length == -1:
                return ("bulk_string", None)
            data = self.file.read(length)
            crlf = self.file.read(2)
            if crlf != b"\r\n":
                raise ValueError(f"Malformed bulk string delimiter: {crlf}")
            return ("bulk_string", data.decode("utf-8", errors="replace"))
        elif prefix == "*":
            count = int(payload)
            if count == -1:
                return ("array", None)
            items = []
            for _ in range(count):
                items.append(self.read_resp())
            return ("array", items)
        else:
            raise ValueError(f"Unknown RESP prefix: {prefix}")

    def cmd(self, *args):
        parts = [f"*{len(args)}\r\n".encode("ascii")]
        for arg in args:
            arg_bytes = str(arg).encode("utf-8")
            parts.append(f"${len(arg_bytes)}\r\n".encode("ascii"))
            parts.append(arg_bytes + b"\r\n")
        self.send_raw(b"".join(parts))
        return self.read_resp()

    def close(self):
        try:
            self.file.close()
            self.sock.close()
        except Exception:
            pass


def _get_java_major(java_exe: str) -> int:
    try:
        res = subprocess.run([java_exe, "-version"], capture_output=True, text=True, timeout=5)
        out = (res.stderr or "") + (res.stdout or "")
        m = re.search(r'version "(\d+)', out)
        if m:
            return int(m.group(1))
    except Exception:
        pass
    return 0


def resolve_java_executable() -> str:
    candidates = []
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        exe_name = "java.exe" if os.name == "nt" else "java"
        candidates.append(str(Path(java_home) / "bin" / exe_name))
    candidates.append("java")

    if os.name == "nt":
        for root in (Path(r"C:\Program Files\Eclipse Adoptium"), Path(r"C:\Program Files\Java")):
            if root.exists():
                for d in sorted(root.glob("jdk-25*"), reverse=True):
                    candidates.append(str(d / "bin" / "java.exe"))

    for cand in candidates:
        if _get_java_major(cand) >= 25:
            return cand
    return "java"


def start_server():
    print(f"[*] Starting jredis on {HOST}:{TEST_PORT}...")
    repo_dir = str(Path(__file__).resolve().parent.parent)
    java_exe = resolve_java_executable()
    cmd = [
        java_exe,
        "-XX:+UseCompactObjectHeaders",
        "-cp",
        "build/classes/java/main",
        "com.jredis.Main",
        "-p",
        str(TEST_PORT),
    ]
    proc = subprocess.Popen(
        cmd,
        cwd=repo_dir,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )

    # Wait for server readiness
    connected = False
    for _ in range(50):
        try:
            s = socket.create_connection((HOST, TEST_PORT), timeout=0.2)
            s.close()
            connected = True
            break
        except (ConnectionRefusedError, OSError):
            time.sleep(0.1)

    if not connected:
        stdout, stderr = proc.communicate(timeout=2)
        print("Server output:\n", stdout.decode(), file=sys.stderr)
        print("Server error:\n", stderr.decode(), file=sys.stderr)
        raise RuntimeError("Failed to connect to jredis server")

    print("[*] jredis server ready and accepting connections.")
    return proc


def run_tests():
    c = RedisClient()
    passed = 0
    failed = 0

    def assert_eq(actual, expected, test_name):
        nonlocal passed, failed
        if actual == expected:
            print(f"  [PASS] {test_name}")
            passed += 1
        else:
            print(f"  [FAIL] {test_name}")
            print(f"         Expected: {expected}")
            print(f"         Actual:   {actual}")
            failed += 1

    print("\n--- 1. Server / Utility Commands ---")
    assert_eq(c.cmd("PING"), ("simple_string", "PONG"), "PING without args")
    assert_eq(c.cmd("PING", "hello"), ("bulk_string", "hello"), "PING with message")
    assert_eq(c.cmd("ECHO", "hello world"), ("bulk_string", "hello world"), "ECHO message")
    assert_eq(c.cmd("FLUSHDB"), ("simple_string", "OK"), "FLUSHDB")
    assert_eq(c.cmd("FLUSHDB", "ASYNC"), ("simple_string", "OK"), "FLUSHDB ASYNC")
    assert_eq(c.cmd("FLUSHDB", "INVALID")[0], "error", "FLUSHDB invalid option rejected")
    assert_eq(c.cmd("DBSIZE"), ("integer", 0), "DBSIZE after flush")
    info_type, info_val = c.cmd("INFO")
    assert_eq(info_type, "bulk_string", "INFO returns bulk string")
    assert "redis_version" in info_val, "INFO contains redis_version"

    cfg_type, cfg_val = c.cmd("CONFIG", "GET", "port")
    assert_eq(cfg_type, "array", "CONFIG GET returns array")
    assert_eq(cfg_val[1], ("bulk_string", str(TEST_PORT)), "CONFIG GET port value")

    print("\n--- 2. String Commands ---")
    assert_eq(c.cmd("SET", "foo", "bar"), ("simple_string", "OK"), "SET basic")
    assert_eq(c.cmd("GET", "foo"), ("bulk_string", "bar"), "GET basic")
    assert_eq(c.cmd("GET", "nonexistent"), ("bulk_string", None), "GET null on missing")

    # NX / XX options
    assert_eq(c.cmd("SET", "foo", "baz", "NX"), ("bulk_string", None), "SET NX fails on existing")
    assert_eq(c.cmd("SET", "newkey", "val", "NX"), ("simple_string", "OK"), "SET NX succeeds on new")
    assert_eq(c.cmd("SET", "foo", "updated", "XX"), ("simple_string", "OK"), "SET XX succeeds on existing")
    assert_eq(c.cmd("SET", "missing", "val", "XX"), ("bulk_string", None), "SET XX fails on missing")

    # EXISTS & DEL
    assert_eq(c.cmd("EXISTS", "foo", "newkey", "ghost"), ("integer", 2), "EXISTS multiple keys")
    assert_eq(c.cmd("DEL", "foo", "newkey", "ghost"), ("integer", 2), "DEL multiple keys")
    assert_eq(c.cmd("EXISTS", "foo"), ("integer", 0), "EXISTS 0 after DEL")

    # INCR / DECR / INCRBY
    assert_eq(c.cmd("INCR", "num"), ("integer", 1), "INCR initializes to 1")
    assert_eq(c.cmd("INCR", "num"), ("integer", 2), "INCR increments to 2")
    assert_eq(c.cmd("DECR", "num"), ("integer", 1), "DECR decrements to 1")
    assert_eq(c.cmd("INCRBY", "num", "50"), ("integer", 51), "INCRBY 50")
    assert_eq(c.cmd("INCRBY", "num", "-20"), ("integer", 31), "INCRBY negative")

    # Math overflow error
    c.cmd("SET", "bigint", "9223372036854775807")
    overflow_resp = c.cmd("INCR", "bigint")
    assert_eq(overflow_resp, ("error", "ERR increment or decrement would overflow"), "INCR overflow error")

    # MSET & MGET
    assert_eq(c.cmd("MSET", "k1", "v1", "k2", "v2", "k3", "v3"), ("simple_string", "OK"), "MSET")
    mget_resp = c.cmd("MGET", "k1", "k2", "missing", "k3")
    assert_eq(mget_resp, ("array", [
        ("bulk_string", "v1"),
        ("bulk_string", "v2"),
        ("bulk_string", None),
        ("bulk_string", "v3"),
    ]), "MGET with present and missing keys")

    print("\n--- 3. Key Expiration, TTL & TYPE ---")
    c.cmd("SET", "exp_sec", "hello")
    assert_eq(c.cmd("EXPIRE", "exp_sec", "20"), ("integer", 1), "EXPIRE key 20 sec")
    ttl_type, ttl_val = c.cmd("TTL", "exp_sec")
    assert_eq(ttl_type, "integer", "TTL returns integer")
    assert 10 <= ttl_val <= 20, f"TTL in valid range: {ttl_val}"

    # PEXPIRE & PTTL
    c.cmd("SET", "exp_ms", "world")
    assert_eq(c.cmd("PEXPIRE", "exp_ms", "50000"), ("integer", 1), "PEXPIRE key 50000 ms")
    pttl_type, pttl_val = c.cmd("PTTL", "exp_ms")
    assert 10000 <= pttl_val <= 50000, f"PTTL in valid range: {pttl_val}"

    # PERSIST
    assert_eq(c.cmd("PERSIST", "exp_ms"), ("integer", 1), "PERSIST removes TTL")
    assert_eq(c.cmd("TTL", "exp_ms"), ("integer", -1), "TTL is -1 for persistent key")
    assert_eq(c.cmd("TTL", "ghostKey"), ("integer", -2), "TTL is -2 for missing key")

    # TYPE
    assert_eq(c.cmd("TYPE", "exp_ms"), ("simple_string", "string"), "TYPE string")
    assert_eq(c.cmd("TYPE", "nonexistent_key"), ("simple_string", "none"), "TYPE none on missing key")

    # Passive expiration verification
    c.cmd("SET", "fast_exp", "bye", "PX", "80")
    assert_eq(c.cmd("GET", "fast_exp"), ("bulk_string", "bye"), "GET before expiry")
    time.sleep(0.12)
    assert_eq(c.cmd("GET", "fast_exp"), ("bulk_string", None), "Passive expiry triggered on GET")

    print("\n--- 4. List Commands ---")
    assert_eq(c.cmd("RPUSH", "mylist", "a", "b", "c"), ("integer", 3), "RPUSH multiple")
    assert_eq(c.cmd("LPUSH", "mylist", "first"), ("integer", 4), "LPUSH single")
    assert_eq(c.cmd("LLEN", "mylist"), ("integer", 4), "LLEN")
    assert_eq(c.cmd("TYPE", "mylist"), ("simple_string", "list"), "TYPE list")

    lrange_resp = c.cmd("LRANGE", "mylist", "0", "-1")
    assert_eq(lrange_resp, ("array", [
        ("bulk_string", "first"),
        ("bulk_string", "a"),
        ("bulk_string", "b"),
        ("bulk_string", "c"),
    ]), "LRANGE 0 -1")

    assert_eq(c.cmd("LPOP", "mylist"), ("bulk_string", "first"), "LPOP single")
    assert_eq(c.cmd("RPOP", "mylist"), ("bulk_string", "c"), "RPOP single")
    assert_eq(c.cmd("LRANGE", "mylist", "0", "-1"), ("array", [
        ("bulk_string", "a"),
        ("bulk_string", "b"),
    ]), "LRANGE remaining")

    # Multi-element LPOP
    assert_eq(c.cmd("LPOP", "mylist", "2"), ("array", [
        ("bulk_string", "a"),
        ("bulk_string", "b"),
    ]), "LPOP with count")
    assert_eq(c.cmd("LLEN", "mylist"), ("integer", 0), "LLEN 0 after popping all")

    print("\n--- 5. Hash Commands ---")
    assert_eq(c.cmd("HSET", "user:1", "name", "Alice", "role", "admin"), ("integer", 2), "HSET multiple fields")
    assert_eq(c.cmd("TYPE", "user:1"), ("simple_string", "hash"), "TYPE hash")
    assert_eq(c.cmd("HGET", "user:1", "name"), ("bulk_string", "Alice"), "HGET existing")
    assert_eq(c.cmd("HGET", "user:1", "email"), ("bulk_string", None), "HGET missing field")
    assert_eq(c.cmd("HEXISTS", "user:1", "role"), ("integer", 1), "HEXISTS present")
    assert_eq(c.cmd("HEXISTS", "user:1", "missing"), ("integer", 0), "HEXISTS missing")
    assert_eq(c.cmd("HLEN", "user:1"), ("integer", 2), "HLEN")

    hmget_resp = c.cmd("HMGET", "user:1", "name", "missing", "role")
    assert_eq(hmget_resp, ("array", [
        ("bulk_string", "Alice"),
        ("bulk_string", None),
        ("bulk_string", "admin"),
    ]), "HMGET")

    assert_eq(c.cmd("HDEL", "user:1", "role", "nonexistent"), ("integer", 1), "HDEL field")
    assert_eq(c.cmd("HLEN", "user:1"), ("integer", 1), "HLEN after HDEL")

    print("\n--- 6. Set Commands ---")
    assert_eq(c.cmd("SADD", "myset", "apple", "banana", "orange"), ("integer", 3), "SADD multiple items")
    assert_eq(c.cmd("TYPE", "myset"), ("simple_string", "set"), "TYPE set")
    assert_eq(c.cmd("SADD", "myset", "apple", "grape"), ("integer", 1), "SADD ignores duplicates")
    assert_eq(c.cmd("SCARD", "myset"), ("integer", 4), "SCARD")
    assert_eq(c.cmd("SISMEMBER", "myset", "banana"), ("integer", 1), "SISMEMBER true")
    assert_eq(c.cmd("SISMEMBER", "myset", "watermelon"), ("integer", 0), "SISMEMBER false")
    assert_eq(c.cmd("SREM", "myset", "orange", "grape"), ("integer", 2), "SREM removes member")
    assert_eq(c.cmd("SCARD", "myset"), ("integer", 2), "SCARD after SREM")

    smembers_type, smembers_items = c.cmd("SMEMBERS", "myset")
    assert_eq(smembers_type, "array", "SMEMBERS returns array")
    member_vals = {item[1] for item in smembers_items}
    assert_eq(member_vals, {"apple", "banana"}, "SMEMBERS members set")

    print("\n--- 7. Pipelining & Inline Commands ---")
    pipeline_req = b"*3\r\n$3\r\nSET\r\n$1\r\nx\r\n$2\r\n42\r\n*2\r\n$3\r\nGET\r\n$1\r\nx\r\n"
    c.send_raw(pipeline_req)
    r1 = c.read_resp()
    r2 = c.read_resp()
    assert_eq(r1, ("simple_string", "OK"), "Pipeline response 1 (SET)")
    assert_eq(r2, ("bulk_string", "42"), "Pipeline response 2 (GET)")

    # Inline PING command
    c.send_raw(b"PING\r\n")
    assert_eq(c.read_resp(), ("simple_string", "PONG"), "Inline PING")

    # Blank inline line ignored without error
    c.send_raw(b"\r\n\r\nPING\r\n")
    assert_eq(c.read_resp(), ("simple_string", "PONG"), "Blank inline lines ignored")

    print("\n--- 8. Handshake Commands (HELLO, CLIENT, SELECT, COMMAND) ---")
    hello_resp = c.cmd("HELLO", "2")
    assert_eq(hello_resp[0], "array", "HELLO 2 returns array")
    assert any(item[1] == "redis" for item in hello_resp[1] if item[1]), "HELLO returns server redis"
    assert_eq(c.cmd("CLIENT", "SETNAME", "pytest"), ("simple_string", "OK"), "CLIENT SETNAME")
    assert_eq(c.cmd("CLIENT", "GETNAME"), ("bulk_string", "pytest"), "CLIENT GETNAME")
    assert_eq(c.cmd("CLIENT", "SETINFO", "lib-name", "redis-py"), ("simple_string", "OK"), "CLIENT SETINFO")
    assert_eq(c.cmd("SELECT", "0"), ("simple_string", "OK"), "SELECT 0")
    assert_eq(c.cmd("COMMAND"), ("array", []), "COMMAND returns array")
    assert_eq(c.cmd("COMMAND", "DOCS"), ("array", []), "COMMAND DOCS returns array")

    print("\n--- 9. Cross-Protocol Attack & Protocol Error Protection ---")
    # Cross-protocol POST attack test
    attack_client = RedisClient()
    attack_client.send_raw(b"POST / HTTP/1.1\r\nHost: 127.0.0.1:6399\r\n\r\n")
    err_resp = attack_client.read_resp()
    assert_eq(err_resp[0], "error", "POST attack responds with error")
    try:
        attack_client.read_line()
        assert_eq(True, False, "POST attack should be closed by server")
    except EOFError:
        assert_eq(True, True, "POST attack connection closed by server")
    attack_client.close()

    # Case-insensitive lowercase HTTP attack
    attack_client2 = RedisClient()
    attack_client2.send_raw(b"  post /submit HTTP/1.1\r\nhost: evil.com\r\n\r\n")
    err_resp2 = attack_client2.read_resp()
    assert_eq(err_resp2[0], "error", "Lowercase POST attack responds with error")
    try:
        attack_client2.read_line()
        assert_eq(True, False, "Lowercase POST attack should be closed by server")
    except EOFError:
        assert_eq(True, True, "Lowercase POST attack connection closed by server")
    attack_client2.close()

    # Unbalanced quotes in inline command
    quote_client = RedisClient()
    quote_client.send_raw(b"SET testkey \"unclosed quote\r\n")
    quote_err = quote_client.read_resp()
    assert_eq(quote_err[0], "error", "Unbalanced quote responds with error")
    assert "unbalanced quotes" in quote_err[1], "Error message identifies unbalanced quotes"
    try:
        quote_client.read_line()
        assert_eq(True, False, "Unbalanced quote connection should be closed by server")
    except EOFError:
        assert_eq(True, True, "Unbalanced quote connection closed by server")
    quote_client.close()

    # Expiration overflow error test
    assert_eq(c.cmd("SET", "overflow_e2e", "val"), ("simple_string", "OK"), "SET for overflow test")
    err_overflow = c.cmd("EXPIRE", "overflow_e2e", "9223372036854775807")
    assert_eq(err_overflow[0], "error", "EXPIRE with overflow responds with error")
    assert "invalid expire time" in err_overflow[1], "Error message indicates invalid expire time"

    # Protocol error closes connection
    proto_client = RedisClient()
    proto_client.send_raw(b"$-5\r\n")
    proto_err = proto_client.read_resp()
    assert_eq(proto_err[0], "error", "Protocol error responds with error")
    assert "ERR Protocol error" in proto_err[1], "Error message starts with ERR Protocol error"
    try:
        proto_client.read_line()
        assert_eq(True, False, "Protocol error connection should be closed by server")
    except EOFError:
        assert_eq(True, True, "Protocol error connection closed by server")
    proto_client.close()

    print("\n--- 10. Concurrent Clients Smoke Test ---")
    concurrency_errors = []

    def worker(worker_id):
        try:
            client = RedisClient()
            for j in range(20):
                k = f"c_key_{worker_id}_{j}"
                v = f"c_val_{worker_id}_{j}"
                set_resp = client.cmd("SET", k, v)
                if set_resp != ("simple_string", "OK"):
                    concurrency_errors.append(f"Worker {worker_id} SET failed")
                get_resp = client.cmd("GET", k)
                if get_resp != ("bulk_string", v):
                    concurrency_errors.append(f"Worker {worker_id} GET mismatch")
            client.close()
        except Exception as e:
            concurrency_errors.append(f"Worker {worker_id} exception: {e}")

    threads = [threading.Thread(target=worker, args=(i,)) for i in range(8)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()

    assert_eq(len(concurrency_errors), 0, f"Concurrent clients finished cleanly ({len(concurrency_errors)} errors)")

    print("\n--- 11. KEYS, SCAN, HSCAN, SSCAN, Transactions, SlowLog & Strict Parsing ---")
    c.cmd("FLUSHDB")
    c.cmd("SET", "scan:1", "v1")
    c.cmd("SET", "scan:2", "v2")
    c.cmd("SET", "other:1", "v3")
    keys_type, keys_items = c.cmd("KEYS", "scan:*")
    assert_eq(keys_type, "array", "KEYS returns array")
    assert_eq({x[1] for x in keys_items}, {"scan:1", "scan:2"}, "KEYS glob filter matches")

    # SCAN pagination
    scanned = set()
    cur = "0"
    for _ in range(10):
        res_type, res_val = c.cmd("SCAN", cur, "MATCH", "scan:*", "COUNT", "1")
        assert_eq(res_type, "array", "SCAN returns 2-element array")
        cur = res_val[0][1]
        for item in res_val[1][1]:
            scanned.add(item[1])
        if cur == "0":
            break
    assert_eq(cur, "0", "SCAN completes back to cursor 0")
    assert_eq(scanned, {"scan:1", "scan:2"}, "SCAN iterates all matching keys")

    # HSCAN and SSCAN
    c.cmd("HSET", "hscan_key", "f1", "1", "f2", "2", "x1", "3")
    hcur, hitems = c.cmd("HSCAN", "hscan_key", "0", "MATCH", "f*", "COUNT", "10")[1]
    assert_eq(hcur[1], "0", "HSCAN completes")
    assert_eq(len(hitems[1]), 4, "HSCAN returns matched field+value pairs")

    c.cmd("SADD", "sscan_key", "m1", "m2", "z1")
    scur, sitems = c.cmd("SSCAN", "sscan_key", "0", "MATCH", "m*", "COUNT", "10")[1]
    assert_eq(scur[1], "0", "SSCAN completes")
    assert_eq({x[1] for x in sitems[1]}, {"m1", "m2"}, "SSCAN returns matched members")

    # Strict integer parsing rejects +1, 01, -0, 1.0
    assert_eq(c.cmd("INCRBY", "strict_num", "+1")[0], "error", "INCRBY rejects leading +")
    assert_eq(c.cmd("EXPIRE", "scan:1", "010")[0], "error", "EXPIRE rejects leading 0")

    # Transactions: MULTI / EXEC / DISCARD
    assert_eq(c.cmd("MULTI"), ("simple_string", "OK"), "MULTI starts transaction")
    assert_eq(c.cmd("SET", "tx_k", "tx_v"), ("simple_string", "QUEUED"), "Command queued in MULTI")
    assert_eq(c.cmd("GET", "tx_k"), ("simple_string", "QUEUED"), "GET queued in MULTI")
    tx_type, tx_res = c.cmd("EXEC")
    assert_eq(tx_type, "array", "EXEC returns array")
    assert_eq(tx_res, [("simple_string", "OK"), ("bulk_string", "tx_v")], "EXEC runs queued batch atomically")

    assert_eq(c.cmd("MULTI"), ("simple_string", "OK"), "MULTI for DISCARD")
    assert_eq(c.cmd("SET", "tx_discard", "nope"), ("simple_string", "QUEUED"), "Queued before DISCARD")
    assert_eq(c.cmd("DISCARD"), ("simple_string", "OK"), "DISCARD cancels transaction")
    assert_eq(c.cmd("GET", "tx_discard"), ("bulk_string", None), "DISCARDed SET did not run")

    # SLOWLOG & enhanced INFO
    assert_eq(c.cmd("SLOWLOG", "LEN")[0], "integer", "SLOWLOG LEN returns integer")
    assert_eq(c.cmd("SLOWLOG", "RESET"), ("simple_string", "OK"), "SLOWLOG RESET")
    _, info_after = c.cmd("INFO")
    assert "keyspace_hits:" in info_after and "keyspace_misses:" in info_after, "INFO includes hit/miss stats"

    # Regression: HSCAN/SSCAN large COUNT with positive cursor
    _, hbig = c.cmd("HSCAN", "hscan_key", "1", "COUNT", "9223372036854775807")
    assert_eq(hbig[0][1], "0", "HSCAN large COUNT completes")
    assert_eq(len(hbig[1][1]), 4, "HSCAN large COUNT from cursor 1 returns remaining entries")
    _, sbig = c.cmd("SSCAN", "sscan_key", "1", "COUNT", "9223372036854775807")
    assert_eq(sbig[0][1], "0", "SSCAN large COUNT completes")
    assert_eq(len(sbig[1][1]), 2, "SSCAN large COUNT from cursor 1 returns remaining members")

    # Regression: CRLF inside unknown command preserves RESP framing
    crlf_err = c.cmd("BAD\r\nCMD")
    assert_eq(crlf_err[0], "error", "Unknown command with CRLF returns error")
    assert_eq(c.cmd("PING"), ("simple_string", "PONG"), "Connection remains framed after CRLF command error")

    # Regression: SET KEEPTTL & EXECABORT
    assert_eq(c.cmd("SET", "keepttl_k", "v1", "EX", "120"), ("simple_string", "OK"), "SET EX 120")
    assert_eq(c.cmd("SET", "keepttl_k", "v2", "KEEPTTL"), ("simple_string", "OK"), "SET KEEPTTL")
    ttl_type, ttl_rem = c.cmd("TTL", "keepttl_k")
    assert ttl_type == "integer" and ttl_rem > 50, f"KEEPTTL preserved TTL ({ttl_rem})"

    assert_eq(c.cmd("MULTI"), ("simple_string", "OK"), "MULTI for EXECABORT")
    assert_eq(c.cmd("SET", "abort_k", "nope"), ("simple_string", "QUEUED"), "Queued before error")
    assert_eq(c.cmd("GET")[0], "error", "Arity error inside MULTI")
    exec_abort = c.cmd("EXEC")
    assert_eq(exec_abort[0], "error", "EXEC returns EXECABORT")
    assert "EXECABORT" in exec_abort[1], "Error message is EXECABORT"
    assert_eq(c.cmd("GET", "abort_k"), ("bulk_string", None), "Aborted transaction did not apply")

    print("\n--- 12. QUIT Command ---")
    quit_client = RedisClient()
    assert_eq(quit_client.cmd("QUIT"), ("simple_string", "OK"), "QUIT responds +OK")
    try:
        # Subsequent read should hit EOF
        quit_client.read_line()
        assert_eq(True, False, "QUIT must close socket connection")
    except EOFError:
        assert_eq(True, True, "QUIT connection cleanly closed by server")
    quit_client.close()

    c.close()

    print("\n=======================================================")
    print(f"Integration Test Results: {passed} PASSED, {failed} FAILED")
    print("=======================================================")
    return failed == 0


def main():
    proc = None
    success = False
    try:
        proc = start_server()
        success = run_tests()
        if not success:
            sys.exit(1)
    finally:
        if proc:
            print("[*] Terminating jredis server process...")
            proc.terminate()
            try:
                proc.wait(timeout=3)
            except subprocess.TimeoutExpired:
                proc.kill()
            if not success:
                try:
                    stdout, stderr = proc.communicate(timeout=2)
                    if stdout:
                        print("[!] Server stdout:\n", stdout.decode(errors="replace"), file=sys.stderr)
                    if stderr:
                        print("[!] Server stderr:\n", stderr.decode(errors="replace"), file=sys.stderr)
                except Exception:
                    pass
            print("[*] Server terminated.")


if __name__ == "__main__":
    main()
