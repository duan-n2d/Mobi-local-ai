import json
import os
import socket
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import Mock, patch
from mobi_ai import supervisor
from mobi_ai.resources import LaunchPlan


class SupervisorTests(TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.manager = supervisor.Supervisor(self.root)
        self.worker = self.root / "fake-server"
        self.worker.write_text(f"#!{sys.executable}\n" + """
import json, sys
from http.server import HTTPServer, BaseHTTPRequestHandler
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        data = {"status":"ok"} if self.path == "/health" else {"data":[{"id":"balanced"}]}
        body = json.dumps(data).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
port = int(sys.argv[sys.argv.index("--port")+1])
HTTPServer(("127.0.0.1", port), Handler).serve_forever()
""")
        self.worker.chmod(0o700)

    def free_port(self):
        with socket.socket() as sock:
            sock.bind(("127.0.0.1",0))
            return sock.getsockname()[1]

    def plan(self, port):
        return LaunchPlan("balanced","cpu",0,"none",4096,4,port,4200,8000,str(self.worker),"/model.gguf",(),())

    def test_launch_status_stop_and_restart(self):
        plan = self.plan(self.free_port())
        record, child = self.manager.start(plan, timeout=5)
        try:
            self.assertEqual(self.manager.status()["state"], "ready")
            self.assertEqual(self.manager.status()["pid"], child.pid)
            with self.assertRaises(ValueError):
                self.manager.start(plan, timeout=5)
            self.assertEqual(self.manager.stop(expected={"wrong":True})["state"],"unchanged")
        finally:
            self.manager.stop()
            child.wait(timeout=5)
        self.assertEqual(self.manager.status()["state"], "stopped")
        again, child2 = self.manager.start(plan, timeout=5)
        try:
            self.assertEqual(self.manager.status()["state"], "ready")
        finally:
            self.manager.stop()
            child2.wait(timeout=5)

    def test_stale_record_never_signals_current_process(self):
        own_pid = os.getpid()
        self.manager.write({"pid": own_pid, "identity": {"start_ticks": -1, "command":[]}, "port":8080})
        with patch.object(supervisor.os, "kill") as kill:
            self.assertEqual(self.manager.stop()["state"],"stopped")
            kill.assert_not_called()

    def test_inaccessible_identity_fails_closed(self):
        self.manager.write({"pid": os.getpid(), "identity": {"start_ticks":1,"command":[]}, "port":8080})
        with patch.object(supervisor, "process_identity", side_effect=PermissionError):
            with self.assertRaises(ValueError):
                self.manager.stop()
        self.assertTrue(self.manager.state_file.exists())

    def test_refuse_occupied_port(self):
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            sock.listen()
            with self.assertRaisesRegex(ValueError, "port"):
                self.manager.start(self.plan(sock.getsockname()[1]), timeout=2)

    def test_failed_start_cleans_record(self):
        self.worker.write_text(f"#!{sys.executable}\nraise SystemExit(7)\n")
        with self.assertRaises(ValueError):
            self.manager.start(self.plan(self.free_port()), timeout=2)
        self.assertFalse(self.manager.state_file.exists())
