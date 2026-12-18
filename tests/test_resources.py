from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import patch
from mobi_ai import resources, runtime


class ResourceTests(TestCase):
    def setUp(self):
        self.tmp = TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.cpu = self.root / "cpu"
        self.gpu = self.root / "gpu"
        self.cpu.touch()
        self.gpu.touch()
        self.cpu.chmod(0o700)
        self.gpu.chmod(0o700)
        for p in runtime.CATALOG.values():
            (self.root / p["file"]).write_bytes(b"GGUFdummy")
        self.addCleanup(patch.stopall)
        patch.object(runtime, "MODEL_DIR", self.root).start()
        patch.object(resources, "binary_for", side_effect=lambda b: self.cpu if b == "cpu" else self.gpu).start()
        self.telemetry = patch.object(resources, "telemetry").start()
        self.telemetry.return_value = {"memory_mib": {"MemAvailable": 8000, "SwapTotal": 12000}, "battery": {"temperature_c": 30}}
        self.probe = patch.object(resources, "probe_vulkan").start()
        self.probe.return_value = {"available": True, "devices": [{"name": "Vulkan0"}], "reason": "ok"}

    def test_cpu_default_explicitly_disables_gpu(self):
        plan = resources.plan()
        self.assertTrue(plan.ready)
        self.assertEqual(plan.backend, "cpu")
        self.assertIn("--device", plan.argv())
        self.assertEqual(plan.argv()[plan.argv().index("--device")+1], "none")
        self.probe.assert_not_called()

    def test_vulkan_plan_partial_offload(self):
        plan = resources.plan("balanced", "vulkan")
        self.assertTrue(plan.ready)
        self.assertEqual((plan.device, plan.gpu_layers), ("Vulkan0", 16))
        self.assertEqual(plan.min_available_mib, 4200 + resources.GPU_RAM_RESERVE_MIB)

    def test_auto_gpu_fallback_under_pressure(self):
        self.telemetry.return_value["memory_mib"]["MemAvailable"] = 4500
        result = resources.plan("balanced", "auto")
        self.assertTrue(result.ready)
        self.assertEqual(result.backend, "cpu")

    def test_ram_pressure_does_not_count_swap(self):
        self.telemetry.return_value["memory_mib"]["MemAvailable"] = 3100
        result = resources.plan("auto")
        self.assertEqual(result.profile, "fast")
        self.assertTrue(result.ready)
        self.assertFalse(resources.plan("balanced").ready)

    def test_explicit_gpu_not_silently_fallback(self):
        self.probe.return_value = {"available":False, "devices":[], "reason":"No device"}
        self.assertFalse(resources.plan("balanced", "vulkan").ready)

    def test_battery_gate_even_with_override(self):
        self.telemetry.return_value["battery"] = {"temperature_c": 47, "percent": 10, "status": "Discharging"}
        p = resources.plan(allow_low_memory=True)
        self.assertFalse(p.ready)
        self.assertEqual(len(p.blockers), 2)

    def test_unknown_ram_auto_conservative(self):
        self.telemetry.return_value["memory_mib"] = {}
        p = resources.plan("auto", "auto")
        self.assertEqual((p.profile, p.backend), ("fast", "cpu"))
        self.assertTrue(p.ready)
        self.assertFalse(resources.plan("fast", "vulkan").ready)

    def test_gpu_layers_cpu_rejected(self):
        with self.assertRaises(ValueError):
            resources.plan("fast", "cpu", gpu_layers=10)

    def test_parse_device_names(self):
        devices = resources.parse_devices("ggml_vulkan log\nAvailable devices:\n  Vulkan0: Adreno 750\n  Vulkan0: duplicate\n  Vulkan1: Other")
        self.assertEqual([d["name"] for d in devices], ["Vulkan0", "Vulkan1"])

    def test_battery_sysfs_units(self):
        (self.root / "temp").write_text("432")
        (self.root / "capacity").write_text("17")
        (self.root / "status").write_text("Discharging")
        self.assertEqual(resources.battery_info(self.root), {"temperature_c":43.2, "percent":17, "status":"Discharging"})

    def test_auto_profile_honors_explicit_vulkan_reserve(self):
        self.telemetry.return_value["memory_mib"]["MemAvailable"] = 4500
        p = resources.plan("auto", "vulkan")
        self.assertTrue(p.ready)
        self.assertEqual((p.profile, p.backend), ("fast", "vulkan"))
