import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from mobi_ai import runtime

class RuntimeTests(unittest.TestCase):
    def test_command_is_local_single_slot(self):
        args = runtime.server_args("balanced", 8080, 4)
        self.assertEqual(args[args.index("--host")+1], "127.0.0.1")
        self.assertEqual(args[args.index("-np")+1], "1")
        self.assertEqual(args[args.index("-c")+1], "4096")
        self.assertEqual(args[args.index("-ngl")+1], "0")

    def test_deep_context_limit(self):
        with self.assertRaises(ValueError):
            runtime.server_args("deep", 8080, 4, 4096)

    def test_bad_parameters(self):
        for port, threads, context in [(0, 4, 4096), (8080, 9, 4096), (8080, 4, 12)]:
            with self.assertRaises(ValueError):
                runtime.server_args("balanced", port, threads, context)

    def test_integrity(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "test.gguf"
            path.write_bytes(b"GGUFexample")
            with patch.dict(runtime.CATALOG["fast"], {"sha256": runtime.sha256(path)}):
                self.assertTrue(runtime.verify("fast", path))
                path.write_bytes(b"GGUFcorrupt")
                self.assertFalse(runtime.verify("fast", path))

    def test_swap_never_counts_as_ram(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "meminfo"
            path.write_text("MemTotal: 12000000 kB\nMemAvailable: 3000000 kB\nSwapTotal: 12000000 kB\n")
            metrics = runtime.meminfo(path)
            self.assertEqual(metrics["MemAvailable"], 3000000 // 1024)
            self.assertEqual(metrics["SwapTotal"], 12000000 // 1024)

if __name__ == "__main__":
    unittest.main()
