"""모의 서버가 수신과 집계를 구분하는지 HTTP 요청으로 검증합니다."""

from concurrent.futures import ThreadPoolExecutor
import http.client
import json
import socket
import threading
import unittest
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from server import Handler, MockAdServer


class ImpressionServerTest(unittest.TestCase):
    def setUp(self):
        self.log_patch = patch.object(Handler, "log_message", lambda *args: None)
        self.log_patch.start()
        self.server = MockAdServer(("127.0.0.1", 0))
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.base = f"http://127.0.0.1:{self.server.server_port}"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=2)
        self.log_patch.stop()

    def get_ad(self, mode="normal"):
        with urlopen(self.base + "/ads?placementId=demo-banner&trackingScenario=" + mode, timeout=3) as response:
            return json.load(response)

    def event(self, ad):
        return {"adId": ad["adId"], "placementId": "demo-banner", "type": "impression"}

    def post(self, event):
        request = Request(self.base + "/events/impression", json.dumps(event).encode(),
                          {"Content-Type": "application/json"}, method="POST")
        try:
            with urlopen(request, timeout=3) as response:
                return response.status, json.load(response)
        except HTTPError as response:
            return response.code, json.loads(response.read() or b"{}")

    def stats(self):
        with urlopen(self.base + "/events", timeout=3) as response:
            return json.load(response)

    def test_같은_광고의_노출을_재전송해도_서버는_한_건만_기록한다(self):
        ad = self.get_ad()
        self.assertEqual(self.base + "/events/impression", ad["impressionUrl"])
        self.assertEqual("recorded", self.post(self.event(ad))[1]["result"])
        self.assertEqual("duplicate", self.post(self.event(ad))[1]["result"])
        self.assertEqual(2, self.stats()["attemptCount"])
        self.assertEqual(1, self.stats()["recordedCount"])

    def test_서버가_기록한_뒤_응답을_끊어도_다음_수신은_중복으로_처리한다(self):
        ad = self.get_ad("drop-response")
        connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=3)
        try:
            connection.request("POST", "/events/impression", json.dumps(self.event(ad)),
                               {"Content-Type": "application/json"})
            with self.assertRaises(http.client.RemoteDisconnected):
                connection.getresponse()
        finally:
            connection.close()
        self.assertEqual(1, self.stats()["recordedCount"])
        self.assertEqual("duplicate", self.post(self.event(ad))[1]["result"])
        self.assertEqual(1, self.stats()["recordedCount"])
        self.assertEqual(1, self.stats()["duplicateCount"])

    def test_동시에_같은_노출을_보내도_최초_기록은_한_건이다(self):
        event = self.event(self.get_ad())
        with ThreadPoolExecutor(max_workers=8) as pool:
            results = list(pool.map(lambda _: self.post(event), range(16)))
        self.assertEqual(1, sum(body["result"] == "recorded" for _, body in results))
        self.assertEqual(15, self.stats()["duplicateCount"])
        self.assertEqual(1, self.stats()["recordedCount"])

    def test_첫_응답이_시간_초과해도_재시도에는_즉시_중복_수신을_응답한다(self):
        ad = self.get_ad("timeout-once")
        event = self.event(ad)
        connection = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=0.25)
        try:
            connection.request("POST", "/events/impression", json.dumps(event),
                               {"Content-Type": "application/json"})
            with self.assertRaises(socket.timeout):
                connection.getresponse()
        finally:
            connection.close()
        self.assertEqual(1, self.stats()["recordedCount"])
        # 다음 요청은 post의 3초 제한 안에 성공해야 하므로 두 응답을 모두 6초 늦추면 실패합니다.
        status, receipt = self.post(event)
        self.assertEqual(200, status)
        self.assertEqual({"adId": ad["adId"], "result": "duplicate"}, receipt)
        stats = self.stats()
        self.assertEqual(2, stats["attemptCount"])
        self.assertEqual(1, stats["recordedCount"])
        self.assertEqual(1, stats["duplicateCount"])

    def test_첫_시도만_실패하면_재시도에서_처음_기록한다(self):
        event = self.event(self.get_ad("retry-once"))
        self.assertEqual(503, self.post(event)[0])
        self.assertEqual(0, self.stats()["recordedCount"])
        self.assertEqual("recorded", self.post(event)[1]["result"])
        self.assertEqual(1, self.stats()["recordedCount"])

    def test_발급하지_않은_ID나_다른_지면과_이벤트는_거부한다(self):
        event = self.event(self.get_ad())
        for invalid in [dict(event, adId="unknown"), dict(event, placementId="other"),
                        dict(event, type="click"), [], {"adId": []}]:
            self.assertEqual(400, self.post(invalid)[0])
        self.assertEqual(0, self.stats()["recordedCount"])

    def test_같은_이미지라도_새_adId로_발급한_광고는_각각_기록한다(self):
        first, second = self.get_ad(), self.get_ad()
        self.assertEqual(first["imageUrl"], second["imageUrl"])
        self.assertNotEqual(first["adId"], second["adId"])
        self.post(self.event(first))
        self.post(self.event(second))
        self.assertEqual(2, self.stats()["recordedCount"])

    def test_실패가_계속되면_시도_내역만_남고_노출은_기록하지_않는다(self):
        event = self.event(self.get_ad("always-fail"))
        self.assertEqual(503, self.post(event)[0])
        self.assertEqual(503, self.post(event)[0])
        self.assertEqual(2, self.stats()["attemptCount"])
        self.assertEqual(0, self.stats()["recordedCount"])

    def test_주소가_없는_응답과_잘못된_주소_응답을_광고와_함께_제공할_수_있다(self):
        missing = self.get_ad("missing-url")
        invalid = self.get_ad("invalid-url")
        self.assertNotIn("impressionUrl", missing)
        self.assertTrue(invalid["impressionUrl"].startswith("file:"))
        self.assertIn("imageUrl", missing)
        self.assertIn("imageUrl", invalid)


if __name__ == "__main__":
    unittest.main()
