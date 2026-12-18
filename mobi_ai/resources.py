"""Best-effort phone telemetry and conservative launch planning.

All memory thresholds are advisory estimates, not measured allocations.
No Android permissions, root, or thermal-protection changes are required.
"""
from __future__ import annotations

import os
import re
import subprocess
from dataclasses import asdict, dataclass
from pathlib import Path
from . import runtime

BACKENDS = ("cpu", "vulkan", "auto")
GPU_RAM_RESERVE_MIB = 768
HOT_BATTERY_C = 45.0
LOW_BATTERY_PERCENT = 15


def read_text(path: Path) -> str | None:
    try:
        return path.read_text().strip()
    except (OSError, UnicodeError):
        return None


def battery_info(root: Path = Path("/sys/class/power_supply/battery")) -> dict:
    result = {"temperature_c": None, "percent": None, "status": read_text(root / "status")}
    for source, key, divisor, low, high in [
        ("temp", "temperature_c", 10, 0, 80), ("capacity", "percent", 1, 0, 100)
    ]:
        value = read_text(root / source)
        try:
            number = int(value) / divisor
            if low <= number <= high:
                result[key] = number
        except (ValueError, TypeError):
            pass
    return result


def telemetry() -> dict:
    return {"memory_mib": runtime.meminfo(), "battery": battery_info(),
            "cpu_count": os.cpu_count(), "load_average": list(os.getloadavg()) if hasattr(os, "getloadavg") else None}


def battery_blockers(battery: dict) -> list[str]:
    problems = []
    temp = battery.get("temperature_c")
    charge = battery.get("percent")
    status = (battery.get("status") or "").lower()
    if temp is not None and temp >= HOT_BATTERY_C:
        problems.append(f"Battery sensor reports {temp:g} °C; cool the phone before inference.")
    if charge is not None and charge < LOW_BATTERY_PERCENT and status in {"discharging", "not charging"}:
        problems.append(f"Battery at {charge:g}% and not charging; recharge before inference.")
    return problems


def binary_for(backend: str) -> Path:
    if backend == "cpu":
        return runtime.BINARY
    if backend == "vulkan":
        return Path(os.environ.get("MOBI_LLAMA_VULKAN_SERVER",
            str(runtime.ROOT / "llama.cpp/build-vulkan/bin/llama-server"))).expanduser()
    raise ValueError("Expected an explicit backend: cpu or vulkan.")


def parse_devices(text: str) -> list[dict]:
    # The upstream --list-devices prints names such as Vulkan0: GPU description.
    devices = []
    seen = set()
    for line in text.splitlines():
        match = re.match(r"^\s*(Vulkan\d+)\s*:\s*(.+)$", line)
        if match and match[1] not in seen:
            devices.append({"name": match[1], "description": match[2].strip()})
            seen.add(match[1])
    return devices


def probe_vulkan(binary: Path | None = None) -> dict:
    binary = binary or binary_for("vulkan")
    if not binary.is_file():
        return {"available": False, "devices": [], "reason": "Vulkan runtime not built."}
    try:
        result = subprocess.run([str(binary), "--list-devices"], stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, text=True, errors="replace", timeout=20, check=False)
        devices = parse_devices(result.stdout)
        if result.returncode != 0:
            return {"available": False, "devices": [], "reason": f"Device probe exited {result.returncode}."}
        return {"available": bool(devices), "devices": devices,
                "reason": "Detected Vulkan device(s)." if devices else "No compatible Vulkan device detected."}
    except (OSError, subprocess.TimeoutExpired) as exc:
        return {"available": False, "devices": [], "reason": f"Device probe failed: {exc}"}


@dataclass(frozen=True)
class LaunchPlan:
    profile: str
    backend: str
    gpu_layers: int
    device: str
    context: int
    threads: int
    port: int
    min_available_mib: int
    available_mib: int | None
    binary: str
    model: str
    blockers: tuple[str, ...]
    warnings: tuple[str, ...]

    @property
    def ready(self) -> bool:
        return not self.blockers

    def as_dict(self) -> dict:
        return {**asdict(self), "ready": self.ready}

    def argv(self, thinking: bool = False) -> list[str]:
        if not self.ready:
            raise ValueError("; ".join(self.blockers))
        return runtime.server_args(self.profile, self.port, self.threads, self.context,
                                   self.gpu_layers, thinking, binary=Path(self.binary), device=self.device, model=Path(self.model))


def plan(profile: str = "balanced", backend: str = "cpu", port: int = 8080,
         threads: int = 4, context: int | None = None, gpu_layers: int | None = None,
         allow_low_memory: bool = False) -> LaunchPlan:
    """Resolve one profile/backend without starting a server or downloading a model."""
    if backend not in BACKENDS or profile not in (*runtime.CATALOG, "auto"):
        raise ValueError("Unknown model profile or backend.")
    if not 1 <= port <= 65535 or not 1 <= threads <= 8:
        raise ValueError("Port must be 1–65535 and threads 1–8.")
    if gpu_layers is not None and not 0 <= gpu_layers <= 999:
        raise ValueError("GPU layers must be 0–999.")
    if backend == "cpu" and gpu_layers not in (None, 0):
        raise ValueError("GPU layers require --backend vulkan or --backend auto.")
    if backend == "vulkan" and gpu_layers == 0:
        raise ValueError("Vulkan requires at least one GPU layer.")
    data = telemetry()
    available = data["memory_mib"].get("MemAvailable")
    blockers = battery_blockers(data["battery"])
    warnings = []
    if data["battery"].get("temperature_c") is None:
        warnings.append("Battery temperature unavailable; monitor heat manually.")
    if available is None:
        warnings.append("Physical RAM availability unknown; close other apps and monitor memory.")
    if profile == "auto":
        if context is not None:
            raise ValueError("Explicit context requires an explicit model profile.")
        # Never automatically load the 8B model. Prefer balanced only with RAM telemetry.
        qualified = [p for p in ("balanced", "fast") if runtime.is_gguf(runtime.model_path(p))]
        if available is None:
            qualified = [p for p in qualified if p == "fast"]
        else:
            reserve = GPU_RAM_RESERVE_MIB if backend == "vulkan" else 0
            qualified = [p for p in qualified if available >= runtime.CATALOG[p]["min_available_mib"] + reserve]
        if qualified:
            profile = qualified[0]
        else:
            raise ValueError("No downloaded fast/balanced model fits the measured RAM; download fast or select a profile explicitly.")
        warnings.append(f"Auto profile selected {profile}.")
    meta = runtime.CATALOG[profile]
    ctx = meta["context"] if context is None else context
    if not 512 <= ctx <= meta["context"]:
        raise ValueError("Context must be 512 to the profile limit.")
    floor = meta["min_available_mib"]
    selected = "cpu"
    device = "none"
    layers = 0
    if backend in {"vulkan", "auto"} and gpu_layers != 0:
        gpu = probe_vulkan()
        fits = available is not None and available >= floor + GPU_RAM_RESERVE_MIB
        if gpu["available"] and (backend == "vulkan" or fits):
            selected = "vulkan"
            device = gpu["devices"][0]["name"]
            layers = gpu_layers if gpu_layers is not None else 16
            floor += GPU_RAM_RESERVE_MIB
            warnings.append("Vulkan is experimental; integrated GPU and CPU share physical RAM.")
        elif backend == "vulkan":
            blockers.append(gpu["reason"] + " Build with bash scripts/bootstrap-termux.sh vulkan, or use CPU.")
        else:
            warnings.append("Auto backend chose CPU: " + (gpu["reason"] if not gpu["available"] else "insufficient/unknown RAM for GPU."))
    if backend == "auto" and gpu_layers not in (None, 0) and selected == "cpu":
        warnings.append("Requested GPU layers not applied because auto selected CPU.")
    if available is not None and available < floor and not allow_low_memory:
        blockers.append(f"Only {available} MiB physical RAM available; recommend {floor} MiB. Close apps or use fast.")
    if allow_low_memory and available is not None and available < floor:
        warnings.append("Advisory RAM gate overridden; Android may terminate the process.")
    if selected == "vulkan" and available is None and not allow_low_memory:
        blockers.append("Cannot verify available physical RAM for GPU; use CPU or explicitly override the RAM gate.")
    binary = binary_for(selected)
    model = runtime.model_path(profile)
    if not binary.is_file() or not os.access(binary, os.X_OK):
        blockers.append(f"Runtime missing/not executable: {binary}. Build the {selected} runtime.")
    if not runtime.is_gguf(model):
        blockers.append(f"Model absent or invalid: run python -m mobi_ai download {profile}.")
    return LaunchPlan(profile, selected, layers, device, ctx, threads, port,
                      floor, available, str(binary.resolve()), str(model.resolve()),
                      tuple(blockers), tuple(warnings))
