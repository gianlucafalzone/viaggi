"""Prove della cassetta: python -m unittest test_server (dalla cartella server)."""
import json
import tempfile
import threading
import unittest
import urllib.error
import urllib.request

import viaggi_server as vs

NAME = "a" * 64


class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = tempfile.TemporaryDirectory()
        vs.DATA = cls.dir.name
        cls.server = vs.serve(0)
        cls.base = f"http://127.0.0.1:{cls.server.server_address[1]}"
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.dir.cleanup()

    def call(self, method, path, body=None):
        data = None if body is None else json.dumps(body).encode()
        req = urllib.request.Request(self.base + path, data=data, method=method)
        try:
            with urllib.request.urlopen(req) as r:
                return r.status, r.read().decode()
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode()

    def test_flow(self):
        self.assertEqual((200, "ok"), self.call("GET", "/salute"))
        self.assertEqual(404, self.call("GET", f"/api/viaggio/{NAME}")[0])
        code, body = self.call("PUT", f"/api/viaggio/{NAME}", {"rev": 0, "dati": "uno"})
        self.assertEqual((200, 1), (code, json.loads(body)["rev"]))
        # chi parte da una revisione vecchia riceve quella di adesso
        code, body = self.call("PUT", f"/api/viaggio/{NAME}", {"rev": 0, "dati": "due"})
        self.assertEqual((409, {"rev": 1, "dati": "uno"}), (code, json.loads(body)))
        self.assertEqual(200, self.call("PUT", f"/viaggi/api/viaggio/{NAME}", {"rev": 1, "dati": "due"})[0])
        code, body = self.call("GET", f"/api/viaggio/{NAME}")
        self.assertEqual({"rev": 2, "dati": "due"}, json.loads(body))

    def test_bad_requests(self):
        self.assertEqual(404, self.call("GET", "/api/viaggio/../../etc/passwd")[0])
        self.assertEqual(404, self.call("GET", "/api/viaggio/ABC")[0])
        self.assertEqual(400, self.call("PUT", f"/api/viaggio/{'b' * 64}", {"rev": "x"})[0])
        self.assertEqual(400, self.call("PUT", f"/api/viaggio/{'b' * 64}", {"rev": 0, "dati": ""})[0])

    def test_rate(self):
        for i in range(vs.RATE[0]):
            self.assertTrue(vs.allowed("1.2.3.4", now=1000 + i * 0.001))
        self.assertFalse(vs.allowed("1.2.3.4", now=1001))
        self.assertTrue(vs.allowed("1.2.3.4", now=1000 + vs.RATE[1] + 1))


if __name__ == "__main__":
    unittest.main()
