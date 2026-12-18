import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from mobi_ai.client import LocalClient

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass
    def send(self, value):
        body = json.dumps(value).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def do_GET(self):
        if self.path == "/v1/models":
            self.send({"data": [{"id":"balanced"}]})
        else:
            self.send({"status":"ok"})
    def do_POST(self):
        payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if payload["model"] != "balanced":
            self.send_error(400)
            return
        self.send({"choices":[{"message":{"content":"Xin chào"}}], "usage":{"completion_tokens":2}})

class ClientTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = ThreadingHTTPServer(("127.0.0.1",0), Handler)
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.client = LocalClient(cls.server.server_port, timeout=5)
    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join()
    def test_health(self):
        self.assertEqual(self.client.request("/health")["status"],"ok")
    def test_completion(self):
        text, result = self.client.complete([{"role":"user","content":"Hi"}])
        self.assertEqual(text,"Xin chào")
        self.assertEqual(result["usage"]["completion_tokens"],2)
    def test_benchmark(self):
        self.assertEqual(len(self.client.benchmark(2)),2)
    def test_unknown_path_rejected(self):
        with self.assertRaises(ValueError):
            self.client.request("/other")

if __name__ == "__main__":
    unittest.main()
