"""
jredis End-to-End Integration Test Runner
Spins up the Java jredis server, executes byte-level RESP protocol commands across
all command families, and asserts strict Redis protocol conformance.
"""

import socket
import subprocess
import time
import sys
import threading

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


def start_server():
    print(f"[*] Starting jredis on {HOST}:{TEST_PORT}...")
    cmd = [
        "java",
        "-cp",
        "build/classes/java/main",
        "com.jredis.Main",
        "-p",
        str(TEST_PORT),
    ]
    proc = subprocess.Popen(
        cmd,
        cwd=r"C:\Users\amaju\OneDrive\Documents\GitHub Repo's\jredis",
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
            print(f"  [FAIL] {test_name}: expected {expected}, got {actual}")
            failed += 1

    print("\n--- 1. Server / Utility Commands ---")
    assert_eq(c.cmd("PING"), ("simple_string", "PONG"), "PING without args")
    assert_eq(c.cmd("PING", "Hello Redis"), ("bulk_string", "Hello Redis"), "PING with message")
    assert_eq(c.cmd("ECHO", "Testing 1 2 3"), ("bulk_string", "Testing 1 2 3"), "ECHO message")
    assert_eq(c.cmd("FLUSHDB"), ("simple_string", "OK"), "FLUSHDB")
    assert_eq(c.cmd("DBSIZE"), ("integer", 0), "DBSIZE after flush")

    info_type, info_val = c.cmd("INFO")
    assert_eq(info_type, "bulk_string", "INFO returns bulk string")
    assert "redis_version" in info_val, "INFO contains redis_version"

    cfg_type, cfg_val = c.cmd("CONFIG", "GET", "port")
    assert_eq(cfg_type, "array", "CONFIG GET returns array")
    assert_eq(cfg_val[1][1], "6379", "CONFIG GET port value")

    print("\n--- 2. String Commands ---")
    assert_eq(c.cmd("SET", "str1", "val1"), ("simple_string", "OK"), "SET basic")
    assert_eq(c.cmd("GET", "str1"), ("bulk_string", "val1"), "GET basic")
    assert_eq(c.cmd("GET", "nonexistent"), ("bulk_string", None), "GET null on missing")

    # NX / XX
    assert_eq(c.cmd("SET", "str1", "val2", "NX"), ("bulk_string", None), "SET NX fails on existing")
    assert_eq(c.cmd("SET", "str2", "val2", "NX"), ("simple_string", "OK"), "SET NX succeeds on new")
    assert_eq(c.cmd("SET", "str1", "updated", "XX"), ("simple_string", "OK"), "SET XX succeeds on existing")
    assert_eq(c.cmd("SET", "nonexistent", "val", "XX"), ("bulk_string", None), "SET XX fails on missing")

    # DEL & EXISTS
    assert_eq(c.cmd("EXISTS", "str1", "str2", "unknown"), ("integer", 2), "EXISTS multiple keys")
    assert_eq(c.cmd("DEL", "str1", "str2", "unknown"), ("integer", 2), "DEL multiple keys")
    assert_eq(c.cmd("EXISTS", "str1"), ("integer", 0), "EXISTS 0 after DEL")

    # INCR / DECR / INCRBY
    assert_eq(c.cmd("INCR", "num"), ("integer", 1), "INCR initializes to 1")
    assert_eq(c.cmd("INCR", "num"), ("integer", 2), "INCR increments to 2")
    assert_eq(c.cmd("DECR", "num"), ("integer", 1), "DECR decrements to 1")
    assert_eq(c.cmd("INCRBY", "num", "50"), ("integer", 51), "INCRBY 50")
    assert_eq(c.cmd("INCRBY", "num", "-20"), ("integer", 31), "INCRBY negative")

    # MSET & MGET
    assert_eq(c.cmd("MSET", "k1", "v1", "k2", "v2", "k3", "v3"), ("simple_string", "OK"), "MSET")
    mget_resp = c.cmd("MGET", "k1", "k2", "missing", "k3")
    assert_eq(mget_resp, ("array", [
        ("bulk_string", "v1"),
        ("bulk_string", "v2"),
        ("bulk_string", None),
        ("bulk_string", "v3"),
    ]), "MGET with present and missing keys")

    print("\n--- 3. Key Expiration & TTL ---")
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

    # Passive expiration verification
    c.cmd("SET", "fast_exp", "bye", "PX", "80")
    assert_eq(c.cmd("GET", "fast_exp"), ("bulk_string", "bye"), "GET before expiry")
    time.sleep(0.12)
    assert_eq(c.cmd("GET", "fast_exp"), ("bulk_string", None), "Passive expiry triggered on GET")

    print("\n--- 4. List Commands ---")
    assert_eq(c.cmd("RPUSH", "mylist", "a", "b", "c"), ("integer", 3), "RPUSH multiple")
    assert_eq(c.cmd("LPUSH", "mylist", "first"), ("integer", 4), "LPUSH single")
    assert_eq(c.cmd("LLEN", "mylist"), ("integer", 4), "LLEN")
    assert_eq(c.cmd("LRANGE", "mylist", "0", "-1"), ("array", [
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

    # Count LPOP
    assert_eq(c.cmd("LPOP", "mylist", "2"), ("array", [
        ("bulk_string", "a"),
        ("bulk_string", "b"),
    ]), "LPOP with count")
    assert_eq(c.cmd("LLEN", "mylist"), ("integer", 0), "LLEN 0 after popping all")

    print("\n--- 5. Hash Commands ---")
    assert_eq(c.cmd("HSET", "user:1", "name", "John", "age", "30"), ("integer", 2), "HSET multiple fields")
    assert_eq(c.cmd("HGET", "user:1", "name"), ("bulk_string", "John"), "HGET existing")
    assert_eq(c.cmd("HGET", "user:1", "missing"), ("bulk_string", None), "HGET missing field")
    assert_eq(c.cmd("HEXISTS", "user:1", "age"), ("integer", 1), "HEXISTS present")
    assert_eq(c.cmd("HEXISTS", "user:1", "nope"), ("integer", 0), "HEXISTS missing")
    assert_eq(c.cmd("HLEN", "user:1"), ("integer", 2), "HLEN")
    assert_eq(c.cmd("HMGET", "user:1", "name", "unknown", "age"), ("array", [
        ("bulk_string", "John"),
        ("bulk_string", None),
        ("bulk_string", "30"),
    ]), "HMGET")
    assert_eq(c.cmd("HDEL", "user:1", "age"), ("integer", 1), "HDEL field")
    assert_eq(c.cmd("HLEN", "user:1"), ("integer", 1), "HLEN after HDEL")

    print("\n--- 6. Set Commands ---")
    assert_eq(c.cmd("SADD", "myset", "x", "y", "z"), ("integer", 3), "SADD multiple items")
    assert_eq(c.cmd("SADD", "myset", "x", "w"), ("integer", 1), "SADD ignores duplicates")
    assert_eq(c.cmd("SCARD", "myset"), ("integer", 4), "SCARD")
    assert_eq(c.cmd("SISMEMBER", "myset", "y"), ("integer", 1), "SISMEMBER true")
    assert_eq(c.cmd("SISMEMBER", "myset", "unknown"), ("integer", 0), "SISMEMBER false")
    assert_eq(c.cmd("SREM", "myset", "x", "unknown"), ("integer", 1), "SREM removes member")
    assert_eq(c.cmd("SCARD", "myset"), ("integer", 3), "SCARD after SREM")

    smembers_type, smembers_items = c.cmd("SMEMBERS", "myset")
    assert_eq(smembers_type, "array", "SMEMBERS returns array")
    members_set = {item[1] for item in smembers_items}
    assert_eq(members_set, {"y", "z", "w"}, "SMEMBERS members set")

    print("\n--- 7. Pipelining & Inline Commands ---")
    # Send multiple commands in one raw TCP buffer
    raw_pipeline = b"*3\r\n$3\r\nSET\r\n$4\r\npkey\r\n$4\r\npval\r\n*2\r\n$3\r\nGET\r\n$4\r\npkey\r\n"
    c.send_raw(raw_pipeline)
    assert_eq(c.read_resp(), ("simple_string", "OK"), "Pipeline response 1 (SET)")
    assert_eq(c.read_resp(), ("bulk_string", "pval"), "Pipeline response 2 (GET)")

    # Inline commands
    c.send_raw(b"PING inline_works\r\n")
    assert_eq(c.read_resp(), ("bulk_string", "inline_works"), "Inline PING")

    print("\n--- 8. Concurrent Clients Test ---")
    threads = []
    concurrency_errors = []

    def client_worker(worker_id):
        try:
            worker_client = RedisClient()
            for j in range(20):
                k = f"conc_{worker_id}_{j}"
                v = f"val_{worker_id}_{j}"
                res = worker_client.cmd("SET", k, v)
                if res != ("simple_string", "OK"):
                    concurrency_errors.append(f"Worker {worker_id} SET failed")
                res = worker_client.cmd("GET", k)
                if res != ("bulk_string", v):
                    concurrency_errors.append(f"Worker {worker_id} GET mismatch")
            worker_client.close()
        except Exception as e:
            concurrency_errors.append(f"Worker {worker_id} exception: {e}")

    for tid in range(8):
        t = threading.Thread(target=client_worker, args=(tid,))
        threads.append(t)
        t.start()

    for t in threads:
        t.join()

    assert_eq(len(concurrency_errors), 0, f"Concurrent clients finished cleanly ({len(concurrency_errors)} errors)")

    print("\n--- 9. QUIT Command ---")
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
            print("[*] Server terminated.")


if __name__ == "__main__":
    main()
