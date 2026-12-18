"""Command-line interface for Mobi Local AI."""
from __future__ import annotations
import argparse
import json
import subprocess
import sys
from pathlib import Path

from . import __version__, runtime, resources, benchmark
from .supervisor import Supervisor
from .client import LocalClient
from .memory import Memory


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="mobi-ai", description="Private, CPU-first on-device AI for Android")
    p.add_argument("--version", action="version", version=__version__)
    p.add_argument("--port", type=int, default=8080, help="Local API port (before subcommand)")
    sub = p.add_subparsers(dest="command", required=True)
    for name, help_text in [
        ("doctor", "Inspect hardware and installed runtime"),
        ("models", "List model profiles and download status"),
        ("health", "Check local inference API"),
        ("devices", "Probe optional Vulkan runtime"),
        ("status", "Inspect managed server"),
        ("stop", "Gracefully stop only the verified managed server"),
    ]:
        sub.add_parser(name, help=help_text)
    for name in ("download", "verify"):
        s = sub.add_parser(name, help=f"{name.capitalize()} a GGUF model")
        s.add_argument("profile", choices=runtime.CATALOG)
    for name, help_text in [("plan", "Preview resource and backend decisions"),
                            ("serve", "Run managed server in foreground"),
                            ("start", "Start managed server in background")]:
        serve = sub.add_parser(name, help=help_text)
        serve.add_argument("profile", choices=(*runtime.CATALOG, "auto"), nargs="?", default="balanced")
        serve.add_argument("--backend", choices=resources.BACKENDS, default="cpu")
        serve.add_argument("--threads", type=int, default=4)
        serve.add_argument("--context", type=int)
        serve.add_argument("--gpu-layers", type=int, help="1–999 layers for Vulkan (default 16)")
        if name != "plan":
            serve.add_argument("--thinking", action="store_true")
            serve.add_argument("--startup-timeout", type=int, default=120)
        serve.add_argument("--allow-low-memory", action="store_true", help="Override only the advisory RAM gate")
    for name in ("ask", "chat"):
        s = sub.add_parser(name, help="Ask once" if name == "ask" else "Start CLI chat")
        if name == "ask":
            s.add_argument("prompt")
        s.add_argument("--session", default="default")
        s.add_argument("--rag", action="store_true", help="Retrieve ingested text excerpts")
        s.add_argument("--no-memory", action="store_true", help="Do not read or write chat history")
        s.add_argument("--max-tokens", type=int, default=256)
    for name in ("ingest", "forget-document"):
        s = sub.add_parser(name, help=f"{name.capitalize()} local text or Markdown")
        s.add_argument("path", type=Path)
    s = sub.add_parser("search", help="Find ingested text by keyword overlap")
    s.add_argument("query")
    for name in ("history", "clear-history"):
        s = sub.add_parser(name, help=f"{name.capitalize()} a chat session")
        s.add_argument("--session", default="default")
    s = sub.add_parser("benchmark", help="Generate and report local latency and throughput")
    s.add_argument("--runs", type=int, default=3)
    s.add_argument("--max-tokens", type=int, default=128)
    s.add_argument("--output", type=Path, help="Save report to a new JSON file")
    s.add_argument("--label", default="", help="Optional benchmark label")
    c = sub.add_parser("compare", help="Compare two or more saved benchmark reports")
    c.add_argument("reports", type=Path, nargs="+")
    return p


def output(value) -> None:
    print(json.dumps(value, ensure_ascii=False, indent=2))


def main(argv=None) -> int:
    args = parser().parse_args(argv)
    cmd = args.command
    try:
        if cmd == "doctor":
            output({**runtime.doctor(), "telemetry": resources.telemetry(),
                    "vulkan_runtime": str(resources.binary_for("vulkan")),
                    "vulkan_runtime_installed": resources.binary_for("vulkan").is_file()})
        elif cmd == "models":
            output({key: {**model, "downloaded": runtime.is_gguf(runtime.model_path(key))} for key, model in runtime.CATALOG.items()})
        elif cmd == "download":
            print(runtime.download(args.profile))
        elif cmd == "verify":
            if not runtime.verify(args.profile):
                raise ValueError("Model absent or checksum mismatch.")
            print("SHA-256 verified.")
        elif cmd in ("serve", "plan", "start"):
            plan = resources.plan(args.profile, args.backend, args.port, args.threads, args.context, args.gpu_layers, args.allow_low_memory)
            if cmd == "plan":
                output(plan.as_dict())
                return 0 if plan.ready else 1
            for warning in plan.warnings:
                print(f"Warning: {warning}", file=sys.stderr)
            if not plan.ready:
                raise ValueError("; ".join(plan.blockers))
            manager = Supervisor()
            print(f"Starting {plan.profile} / {plan.backend} on localhost; log: {manager.log_file}", flush=True)
            if cmd == "start":
                record, _ = manager.start(plan, args.thinking, args.startup_timeout)
                output({"state": "ready", "pid": record["pid"], "profile": plan.profile, "backend": plan.backend,
                        "url": f"http://127.0.0.1:{plan.port}", "log": str(manager.log_file)})
            else:
                manager.foreground(plan, args.thinking, args.startup_timeout)
        elif cmd == "devices":
            output(resources.probe_vulkan())
        elif cmd == "status":
            output(Supervisor().status())
        elif cmd == "stop":
            output(Supervisor().stop())
        elif cmd == "health":
            output(LocalClient(args.port).request("/health"))
        elif cmd == "benchmark":
            result = benchmark.report(args.port, args.runs, args.max_tokens, args.label)
            if args.output is not None:
                benchmark.write_report(args.output, result)
            output(result)
        elif cmd == "compare":
            output(benchmark.compare(args.reports))
        else:
            with Memory() as mem:
                if cmd == "ingest":
                    print(f"Ingested {mem.ingest(args.path)} chunks.")
                elif cmd == "forget-document":
                    print(f"Removed {mem.forget_document(args.path)} chunks.")
                elif cmd == "search":
                    output(mem.search(args.query))
                elif cmd == "history":
                    output(mem.history(args.session, 100))
                elif cmd == "clear-history":
                    print(f"Removed {mem.clear_history(args.session)} messages.")
                elif cmd in ("ask", "chat"):
                    client = LocalClient(args.port)
                    def ask(prompt):
                        messages = mem.messages(args.session, prompt, args.rag, not args.no_memory)
                        answer, _ = client.complete(messages, args.max_tokens)
                        if not answer.strip():
                            raise ValueError("Model returned no visible answer. Disable thinking or increase max tokens.")
                        if not args.no_memory:
                            mem.save_turn(args.session, prompt, answer)
                        print(answer, flush=True)
                    if cmd == "ask":
                        ask(args.prompt)
                    else:
                        print("Offline chat. /exit to leave. Use --no-memory to avoid saving history.")
                        while True:
                            try:
                                prompt = input("\nYou > ").strip()
                            except EOFError:
                                break
                            if prompt == "/exit":
                                break
                            if prompt:
                                try:
                                    ask(prompt)
                                except ValueError as exc:
                                    print(f"Error: {exc}", file=sys.stderr)
        return 0
    except KeyboardInterrupt:
        return 130
    except (OSError, ValueError, TimeoutError, subprocess.CalledProcessError) as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
