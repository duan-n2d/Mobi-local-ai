"""Model catalog, integrity checks and local llama.cpp launch arguments."""
from __future__ import annotations

import hashlib
import json
import os
import platform
import shutil
import subprocess
from pathlib import Path

ROOT = Path(os.environ.get("MOBI_AI_HOME", "~/.mobi-local-ai")).expanduser()
CATALOG = json.loads(Path(__file__).with_name("models.json").read_text())
MODEL_DIR = ROOT / "models"
BINARY = Path(os.environ.get("MOBI_LLAMA_SERVER", str(ROOT / "llama.cpp/build/bin/llama-server"))).expanduser()


def meminfo(path: Path = Path("/proc/meminfo")) -> dict[str, int]:
    """Linux/Android memory metrics in MiB, without treating swap as RAM."""
    try:
        result = {}
        for line in path.read_text().splitlines():
            key, _, value = line.partition(":")
            if key in {"MemTotal", "MemAvailable", "SwapTotal", "SwapFree"}:
                result[key] = int(value.split()[0]) // 1024
        return result
    except (OSError, ValueError, IndexError):
        return {}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda: f.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def model_path(profile: str) -> Path:
    return MODEL_DIR / CATALOG[profile]["file"]


def is_gguf(path: Path) -> bool:
    try:
        with path.open("rb") as f:
            return f.read(4) == b"GGUF"
    except OSError:
        return False


def verify(profile: str, path: Path | None = None) -> bool:
    path = path if path is not None else model_path(profile)
    return is_gguf(path) and sha256(path) == CATALOG[profile]["sha256"]


def download(profile: str) -> Path:
    model = CATALOG[profile]
    path = model_path(profile)
    MODEL_DIR.mkdir(parents=True, exist_ok=True, mode=0o700)
    if path.exists():
        if not verify(profile, path):
            raise ValueError(f"Checksum mismatch: {path}. Move it aside before retrying.")
        return path
    partial = path.with_suffix(".gguf.part")
    expected = int(model["size_gb"] * 1_000_000_000)
    remaining = max(0, expected - (partial.stat().st_size if partial.exists() else 0))
    if shutil.disk_usage(MODEL_DIR).free < remaining + 256 * 1024**2:
        raise ValueError("Insufficient free storage for model download.")
    url = f"https://huggingface.co/{model['repo']}/resolve/main/{model['file']}"
    subprocess.run([
        "curl", "--fail", "--location", "--retry", "3", "--connect-timeout", "30",
        "--continue-at", "-", "--output", str(partial), url
    ], check=True)
    if not verify(profile, partial):
        raise ValueError(f"Checksum mismatch: {partial}. Remove the partial file before retrying.")
    partial.replace(path)
    return path


def server_args(profile: str, port: int, threads: int, context: int | None = None,
                gpu_layers: int = 0, thinking: bool = False) -> list[str]:
    if not 1 <= port <= 65535 or not 1 <= threads <= 8:
        raise ValueError("Port must be 1–65535 and threads 1–8.")
    if gpu_layers < 0:
        raise ValueError("GPU layers must be nonnegative.")
    ctx = CATALOG[profile]["context"] if context is None else context
    if ctx < 512 or ctx > CATALOG[profile]["context"]:
        raise ValueError("Context must be 512 to the profile limit.")
    return [
        str(BINARY), "-m", str(model_path(profile)), "--alias", profile,
        "--host", "127.0.0.1", "--port", str(port), "-t", str(threads),
        "-c", str(ctx), "-np", "1", "-ngl", str(gpu_layers),
        "--reasoning", "on" if thinking else "off"
    ]


def start_server(profile: str, port: int, threads: int, context: int | None,
                 gpu_layers: int, thinking: bool, allow_low_memory: bool = False) -> None:
    if not BINARY.is_file():
        raise ValueError(f"llama-server not found at {BINARY}. Run bash scripts/bootstrap-termux.sh.")
    path = model_path(profile)
    if not is_gguf(path):
        raise ValueError(f"Model missing or invalid. Run python -m mobi_ai download {profile}.")
    available = meminfo().get("MemAvailable")
    floor = CATALOG[profile]["min_available_mib"]
    if available is not None and available < floor and not allow_low_memory:
        raise ValueError(f"Only {available} MiB available (recommend {floor} MiB). Close apps or use fast.")
    if available is None:
        print("Warning: available physical RAM could not be measured.", flush=True)
    argv = server_args(profile, port, threads, context, gpu_layers, thinking)
    print(f"Starting {profile} at http://127.0.0.1:{port} (Ctrl-C to stop)", flush=True)
    os.execv(str(BINARY), argv)


def doctor() -> dict:
    storage = ROOT
    while not storage.exists() and storage != storage.parent:
        storage = storage.parent
    return {
        "machine": platform.machine(), "system": platform.system(),
        "memory_mib": meminfo(), "disk_free_mib": shutil.disk_usage(storage).free // 1024**2,
        "runtime": str(BINARY), "runtime_installed": BINARY.is_file(),
        "data_dir": str(ROOT), "note": "Swap is not physical RAM. GPU/NPU acceleration is not assumed."
    }
