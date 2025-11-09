#!/usr/bin/env bash
set -euo pipefail

: "${LINE_ID:?Must set LINE_ID}"
: "${TARGET_HOST:?Must set TARGET_HOST}"
: "${TARGET_PORT:=25565}"
: "${LISTEN_PORT:=8080}"
: "${SHARED_SECRET:?Must set SHARED_SECRET}"
: "${SAMPLE_COUNT:=3}"
: "${SAMPLE_TIMEOUT:=1.5}"

python3 - <<'PY'
import hmac
import json
import os
import socket
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, HTTPServer

LINE_ID = os.environ["LINE_ID"]
TARGET_HOST = os.environ["TARGET_HOST"]
TARGET_PORT = int(os.environ.get("TARGET_PORT", "25565"))
LISTEN_PORT = int(os.environ.get("LISTEN_PORT", "8080"))
SHARED_SECRET = os.environ["SHARED_SECRET"].encode()
SAMPLE_COUNT = int(os.environ.get("SAMPLE_COUNT", "3"))
SAMPLE_TIMEOUT = float(os.environ.get("SAMPLE_TIMEOUT", "1.5"))


def measure_latency() -> float:
    attempts = []
    for _ in range(SAMPLE_COUNT):
        start = time.perf_counter()
        try:
            with socket.create_connection((TARGET_HOST, TARGET_PORT), timeout=SAMPLE_TIMEOUT):
                pass
        except OSError:
            continue
        else:
            elapsed_ms = (time.perf_counter() - start) * 1000.0
            attempts.append(elapsed_ms)
    if not attempts:
        return -1.0
    attempts.sort()
    midpoint = len(attempts) // 2
    if len(attempts) % 2:
        return attempts[midpoint]
    return (attempts[midpoint - 1] + attempts[midpoint]) / 2


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        return

    def do_GET(self):
        latency = measure_latency()
        timestamp = int(datetime.now(tz=timezone.utc).timestamp())
        payload = f"{LINE_ID}:{max(int(latency), -1)}:{timestamp}".encode()
        signature = hmac.new(SHARED_SECRET, payload, "sha256").hexdigest()
        body = {
            "latencyMs": max(int(latency), -1),
            "timestamp": timestamp,
            "signature": signature,
        }
        encoded = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(encoded)))
        self.end_headers()
        self.wfile.write(encoded)


def main():
    server = HTTPServer(("0.0.0.0", LISTEN_PORT), Handler)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
PY
