"""Repeatable comparison reports, without claiming on-device measurements."""
from __future__ import annotations

import json
import statistics
import time
import os
from pathlib import Path
from .client import LocalClient
from .resources import telemetry, battery_blockers
from .supervisor import Supervisor
from . import __version__, runtime


PROMPT = "Explain in Vietnamese how a data warehouse differs from a data lake. Give three examples."
SCHEMA = 1


def median(values):
    valid = [v for v in values if isinstance(v, (int, float)) and not isinstance(v, bool)]
    return round(statistics.median(valid), 3) if valid else None


def report(port: int, runs: int, max_tokens: int, label: str = "") -> dict:
    if not 1 <= runs <= 10 or not 1 <= max_tokens <= 1024:
        raise ValueError("Runs must be 1–10 and max-tokens 1–1024.")
    client = LocalClient(port)
    supervisor = Supervisor()
    status = supervisor.status()
    managed = status.get("port") == port and status.get("state") == "ready"
    config = {k: status.get(k) for k in ("profile", "backend", "threads", "context", "gpu_layers")} if managed else None
    if managed and not os.environ.get("MOBI_LLAMA_VULKAN_SERVER" if status["backend"] == "vulkan" else "MOBI_LLAMA_SERVER"):
        revision_file = runtime.ROOT / f"runtime-revision-{status['backend']}.txt"
        try:
            revision = revision_file.read_text().strip()
        except OSError:
            revision = None
    else:
        revision = None
    active = client.active_model()
    rows = []
    def require_same_server():
        if managed:
            current = supervisor.status()
            if current.get("state") != "ready" or any(current.get(k) != status.get(k) for k in ("pid", "started_at", "profile", "backend", "port")):
                raise ValueError("Managed server changed during benchmark.")
    for i in range(runs):
        require_same_server()
        before = telemetry()
        blockers = battery_blockers(before["battery"])
        if blockers:
            raise ValueError("; ".join(blockers) + " Benchmark stopped.")
        start = time.monotonic()
        _, payload = client.complete([{"role": "user", "content": PROMPT}], max_tokens, 0.0)
        elapsed = time.monotonic() - start
        if client.active_model() != active:
            raise ValueError("Active model changed during benchmark.")
        require_same_server()
        after = telemetry()
        count = payload.get("usage", {}).get("completion_tokens")
        timings = payload.get("timings")
        timings = timings if isinstance(timings, dict) else {}
        rows.append({"run": i + 1, "wall_seconds": round(elapsed, 3),
                     "completion_tokens": count,
                     "end_to_end_tokens_per_second": round(count / elapsed, 2) if isinstance(count, int) and elapsed > 0 else None,
                     "decode_tokens_per_second": timings.get("predicted_per_second"),
                     "prompt_tokens_per_second": timings.get("prompt_per_second"),
                     "telemetry_before": before, "telemetry_after": after})
    return {"schema": SCHEMA, "mobi_version": __version__, "timestamp": time.time(),
            "label": label, "model": active, "managed_config": config, "runtime_revision": revision,
            "prompt": PROMPT, "generation_limit": max_tokens, "runs": rows,
            "summary": {k: median([r[k] for r in rows]) for k in
                        ("wall_seconds", "completion_tokens", "end_to_end_tokens_per_second", "decode_tokens_per_second", "prompt_tokens_per_second")}}


def write_report(path: Path, data: dict) -> None:
    # Never overwrite an earlier measurement by accident.
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
        f.write("\n")


def compare(paths: list[Path]) -> dict:
    if len(paths) < 2:
        raise ValueError("Provide at least two benchmark reports.")
    reports = []
    for path in paths:
        data = json.loads(path.read_text())
        if data.get("schema") != SCHEMA or not isinstance(data.get("summary"), dict):
            raise ValueError(f"Unsupported benchmark report: {path}")
        reports.append(data)
    first = reports[0]
    for data in reports[1:]:
        if any(data.get(k) != first.get(k) for k in ("prompt", "generation_limit", "model")):
            raise ValueError("Reports must use the same model, prompt and generation limit.")
    base = first["summary"].get("decode_tokens_per_second")
    rows = []
    for path, data in zip(paths, reports):
        speed = data["summary"].get("decode_tokens_per_second")
        rows.append({"file": str(path), "label": data.get("label"), "managed_config": data.get("managed_config"),
                     "runtime_revision": data.get("runtime_revision"), **data["summary"],
                     "decode_speedup_vs_first": round(speed / base, 3) if isinstance(speed, (int, float)) and isinstance(base, (int, float)) and base > 0 else None})
    return {"model": first["model"], "generation_limit": first["generation_limit"],
            "reports": rows, "note": "Same prompt/model/limit enforced. Check runtime revisions, context, threads, thermals and output token counts before drawing conclusions."}
