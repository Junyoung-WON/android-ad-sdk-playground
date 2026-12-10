#!/usr/bin/env python3
"""Local banner ads and impression delivery experiments; no external ad service."""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import socket
import threading
import struct
import time
from urllib.parse import parse_qs, urlparse
from uuid import uuid4
import zlib


def banner_png():
    """Deterministic 640x200 RGB test pattern, generated without image dependencies."""
    width, height = 640, 200
    rows = bytearray()
    for y in range(height):
        rows.append(0)  # PNG filter: None
        for x in range(width):
            if 32 <= x < 168 and 32 <= y < 168:
                color = (110, 231, 183)
            elif 208 <= x < 580 and (50 <= y < 78 or 98 <= y < 118):
                color = (239, 246, 255)
            elif 208 <= x < 410 and 142 <= y < 166:
                color = (147, 197, 253)
            else:
                color = (30, 64 + x * 30 // width, 130 + y * 30 // height)
            rows.extend(color)

    def chunk(name, data):
        return struct.pack("!I", len(data)) + name + data + struct.pack("!I", zlib.crc32(name + data))

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack("!2I5B", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(bytes(rows)))
            + chunk(b"IEND", b""))


BANNER = banner_png()


TRACKING_SCENARIOS = {"normal", "retry-once", "drop-response", "always-fail", "slow", "missing-url", "invalid-url", "timeout-once"}


class ImpressionStore:
    """발급한 광고와 노출 수신 이력을 서버 실행 중 메모리에 보관합니다."""

    def __init__(self):
        self._lock = threading.Lock()
        self._issued = {}
        self._attempts = []
        self._records = {}

    def issue(self, placement_id, scenario):
        ad_id = str(uuid4())
        with self._lock:
            self._issued[ad_id] = (placement_id, scenario)
        return ad_id

    def receive(self, payload):
        """중복 확인과 최초 기록을 같은 잠금 안에서 처리합니다."""
        with self._lock:
            if not isinstance(payload, dict):
                return 400, {"error": "expected_object"}, False, 0
            ad_id = payload.get("adId")
            placement = payload.get("placementId")
            if (not isinstance(ad_id, str) or not isinstance(placement, str)
                    or payload.get("type") != "impression"):
                return 400, {"error": "invalid_event"}, False, 0
            issued = self._issued.get(ad_id)
            if issued is None or issued[0] != placement:
                return 400, {"error": "unknown_ad_or_placement"}, False, 0
            scenario = issued[1]
            attempt = 1 + sum(item["adId"] == ad_id for item in self._attempts)
            if scenario == "always-fail" or (scenario == "retry-once" and attempt == 1):
                self._attempts.append({"adId": ad_id, "attempt": attempt, "result": "temporary_failure"})
                return 503, {"error": "temporary_failure"}, False, 0
            duplicate = ad_id in self._records
            if not duplicate:
                self._records[ad_id] = {"adId": ad_id, "placementId": placement, "type": "impression"}
            result = "duplicate" if duplicate else "recorded"
            self._attempts.append({"adId": ad_id, "attempt": attempt, "result": result})
            # 기록은 응답보다 먼저 확정합니다. 응답만 유실돼도 최초 기록을 되돌리지 않습니다.
            disconnect = scenario == "drop-response" and attempt == 1
            # timeout-once는 첫 응답만 늦추고, 재시도에는 기록된 이벤트의 duplicate를 즉시 응답합니다.
            delay = 6 if scenario == "slow" or (scenario == "timeout-once" and attempt == 1) else 0
            return 200, {"result": result, "adId": ad_id}, disconnect, delay

    def snapshot(self):
        with self._lock:
            return {
                "attemptCount": len(self._attempts),
                "recordedCount": len(self._records),
                "duplicateCount": sum(item["result"] == "duplicate" for item in self._attempts),
                "events": [dict(item) for item in self._records.values()],
                "attempts": [dict(item) for item in self._attempts],
            }


class MockAdServer(ThreadingHTTPServer):
    request_queue_size = 32

    def __init__(self, address):
        self.impressions = ImpressionStore()
        super().__init__(address, Handler)


class Handler(BaseHTTPRequestHandler):
    def send_body(self, status, body=b"", content_type="application/json; charset=utf-8"):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass  # Cancellation/timeout on the client is an expected scenario.

    def do_GET(self):
        url = urlparse(self.path)
        if url.path == "/events":
            self.send_body(200, json.dumps(self.server.impressions.snapshot()).encode("utf-8"))
            return
        if url.path == "/banner.png":
            self.send_body(200, BANNER, "image/png")
            return
        if url.path == "/broken.png":
            self.send_body(200, b"not a PNG image", "image/png")
            return
        if url.path != "/ads":
            self.send_body(404)
            return
        query = parse_qs(url.query)
        if query.get("placementId", [""])[-1] != "demo-banner":
            self.send_body(204)
            return
        scenario = query.get("scenario", ["normal"])[-1]
        try:
            delay_ms = int(query.get("delayMs", ["0"])[-1])
        except ValueError:
            self.send_body(400, b'{"error":"delayMs must be an integer"}')
            return
        if not 0 <= delay_ms <= 4000:
            self.send_body(400, b'{"error":"delayMs must be between 0 and 4000"}')
            return
        # 실험 지연은 SDK가 아니라 서버에서 제어한다.
        if scenario != "slow":
            time.sleep(delay_ms / 1000)
        if scenario == "no-fill":
            self.send_body(204)
            return
        if scenario == "http-error":
            self.send_body(503)
            return
        if scenario == "invalid-response":
            self.send_body(200, b'{"adId": "missing-image-url"}')
            return
        if scenario == "slow":
            time.sleep(8)  # Longer than the SDK's 5-second per-call timeout.
        elif scenario not in {"normal", "image-failure"}:
            self.send_body(400)
            return
        tracking = query.get("trackingScenario", ["normal"])[-1]
        if tracking not in TRACKING_SCENARIOS:
            self.send_body(400, b'{"error":"unknown trackingScenario"}')
            return
        image = "broken.png" if scenario == "image-failure" else "banner.png"
        # 같은 이미지라도 새로 제공한 광고 응답은 다른 adId로 구분한다.
        payload = {
            "adId": self.server.impressions.issue("demo-banner", tracking),
            "imageUrl": f"http://{self.headers['Host']}/{image}",
        }
        if tracking != "missing-url":
            payload["impressionUrl"] = ("file:///invalid-tracking" if tracking == "invalid-url"
                                        else f"http://{self.headers['Host']}/events/impression")
        self.send_body(200, json.dumps(payload).encode("utf-8"))


    def do_POST(self):
        if urlparse(self.path).path != "/events/impression":
            self.send_body(404)
            return
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        if not 0 < length <= 4096:
            self.send_body(413 if length > 4096 else 400)
            return
        if self.headers.get("Content-Type", "").split(";")[0].strip().lower() != "application/json":
            self.send_body(415)
            return
        try:
            payload = json.loads(self.rfile.read(length).decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            self.send_body(400, b'{"error":"invalid_json"}')
            return
        status, result, disconnect, delay = self.server.impressions.receive(payload)
        receipt_log = {
            "adId": payload.get("adId") if isinstance(payload, dict) else None,
            "httpStatus": status,
            **result,
        }
        print("Impression receipt: " + json.dumps(receipt_log), flush=True)
        if disconnect:
            self.close_connection = True
            try:
                self.connection.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            return
        if delay:
            time.sleep(delay)
        self.send_body(status, json.dumps(result).encode("utf-8"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8080)
    args = parser.parse_args()
    server = MockAdServer(("127.0.0.1", args.port))
    print(f"Mock ad server: http://127.0.0.1:{args.port}/ads", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
