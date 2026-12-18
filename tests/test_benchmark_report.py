import json
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import patch
from mobi_ai import benchmark


class BenchmarkReportTests(TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def test_mock_report(self):
        with patch.object(benchmark, "LocalClient") as client_class, patch.object(benchmark, "Supervisor") as supervisor, patch.object(benchmark, "telemetry") as telemetry:
            supervisor.return_value.status.return_value = {"state": "stopped"}
            telemetry.return_value = {"memory_mib":{"MemAvailable":5000},"battery": {"temperature_c":30}}
            client_class.return_value.active_model.return_value = "balanced"
            client_class.return_value.complete.return_value = ("example", {"usage":{"completion_tokens":16},"timings":{"predicted_per_second":7.5,"prompt_per_second":12}})
            report = benchmark.report(8080, 3, 128, "cpu")
            self.assertEqual(report["summary"]["decode_tokens_per_second"], 7.5)
            self.assertEqual(len(report["runs"]), 3)
            self.assertIsNone(report["managed_config"])
            self.assertEqual(client_class.return_value.complete.call_count, 3)

    def test_compare_and_no_overwrite(self):
        first = self.root / "one.json"
        second = self.root / "two.json"
        base = {"schema":1, "model":"balanced", "prompt":"same", "generation_limit":128,
                "summary":{"decode_tokens_per_second":8}}
        benchmark.write_report(first, base)
        benchmark.write_report(second, {**base, "summary":{"decode_tokens_per_second":12}})
        result = benchmark.compare([first, second])
        self.assertEqual(result["reports"][1]["decode_speedup_vs_first"],1.5)
        with self.assertRaises(FileExistsError):
            benchmark.write_report(first, base)

    def test_reject_unmatched_prompt(self):
        paths = [self.root / "a.json", self.root / "b.json"]
        for i, path in enumerate(paths):
            benchmark.write_report(path, {"schema":1, "model":"balanced", "prompt":str(i), "generation_limit":128,
                                          "summary":{"decode_tokens_per_second":7}})
        with self.assertRaises(ValueError):
            benchmark.compare(paths)

    def test_abort_hot_benchmark(self):
        with patch.object(benchmark, "LocalClient") as client_class, patch.object(benchmark, "Supervisor") as supervisor, patch.object(benchmark, "telemetry") as telemetry:
            supervisor.return_value.status.return_value = {"state": "stopped"}
            telemetry.return_value = {"memory_mib":{},"battery":{"temperature_c":46}}
            with self.assertRaisesRegex(ValueError, "cool"):
                benchmark.report(8080,1,128)
            client_class.return_value.complete.assert_not_called()

    def test_refuses_changed_managed_server(self):
        with patch.object(benchmark, "LocalClient") as client_class, patch.object(benchmark, "Supervisor") as supervisor, patch.object(benchmark, "telemetry") as telemetry:
            status = {"state":"ready","port":8080,"pid":101,"started_at":123,"profile":"balanced","backend":"cpu","threads":4,"context":4096,"gpu_layers":0}
            supervisor.return_value.status.side_effect = [status, status, {**status, "pid":102}]
            telemetry.return_value = {"memory_mib":{},"battery":{"temperature_c":30}}
            client_class.return_value.active_model.return_value = "balanced"
            client_class.return_value.complete.return_value = ("example", {"usage":{"completion_tokens":1}})
            with self.assertRaisesRegex(ValueError, "changed"):
                benchmark.report(8080,1,128)
