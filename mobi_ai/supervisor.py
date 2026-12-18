"""Single-instance, loopback-only server lifecycle for Termux/Linux.

Only signal a process whose recorded PID, start time, boot ID and command line
still match. Stale or inaccessible process records never authorize a signal.
"""
from __future__ import annotations

import contextlib
import fcntl
import json
import os
import signal
import socket
import subprocess
import time
from pathlib import Path
from . import runtime
from .client import LocalClient
from .resources import LaunchPlan


def boot_id() -> str | None:
    try:
        return Path("/proc/sys/kernel/random/boot_id").read_text().strip()
    except OSError:
        return None


def process_identity(pid: int) -> dict | None:
    """None means gone/zombie; access errors propagate rather than imply exit."""
    try:
        raw = Path(f"/proc/{pid}/stat").read_text()
        fields = raw[raw.rindex(")") + 2:].split()
        if fields[0] == "Z":
            return None
        cmd = Path(f"/proc/{pid}/cmdline").read_bytes().split(b"\0")
        return {"start_ticks": int(fields[19]), "command": [os.fsdecode(x) for x in cmd if x]}
    except (FileNotFoundError, ProcessLookupError):
        return None


def port_free(port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            sock.bind(("127.0.0.1", port))
            return True
        except OSError:
            return False


class Supervisor:
    def __init__(self, root: Path | None = None):
        self.root = (root or runtime.ROOT).resolve()
        self.root.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.state_file = self.root / "server-state.json"
        self.log_file = self.root / "server.log"
        self.lock_file = self.root / "server.lock"

    @contextlib.contextmanager
    def locked(self):
        with self.lock_file.open("a") as f:
            os.chmod(self.lock_file, 0o600)
            fcntl.flock(f, fcntl.LOCK_EX)
            yield

    def read(self) -> dict | None:
        try:
            obj = json.loads(self.state_file.read_text())
        except FileNotFoundError:
            return None
        if not isinstance(obj, dict) or not isinstance(obj.get("pid"), int) or obj["pid"] <= 1:
            raise ValueError("Invalid server state; inspect it manually before starting or stopping.")
        if not isinstance(obj.get("identity"), dict) or not isinstance(obj.get("port"), int) or not 1 <= obj["port"] <= 65535:
            raise ValueError("Invalid process identity in server state.")
        return obj

    def write(self, record: dict) -> None:
        temp = self.state_file.with_suffix(".tmp")
        with os.fdopen(os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
            json.dump(record, f)
        os.chmod(temp, 0o600)
        temp.replace(self.state_file)

    def active(self, record: dict) -> bool:
        recorded_boot = record.get("boot_id")
        current_boot = boot_id()
        if recorded_boot and current_boot and recorded_boot != current_boot:
            return False
        try:
            identity = process_identity(record["pid"])
            return identity is not None and identity == record["identity"]
        except (OSError, ValueError, IndexError) as exc:
            raise ValueError("Cannot verify recorded process identity; refusing to signal or replace it.") from exc

    def health(self, record: dict, timeout: int = 2) -> bool:
        try:
            client = LocalClient(record["port"], timeout=timeout)
            return client.request("/health").get("status") == "ok" and client.active_model() == record["profile"]
        except (OSError, ValueError, TimeoutError, KeyError, IndexError):
            return False

    def status(self) -> dict:
        with self.locked():
            record = self.read()
            if record is None:
                return {"state": "stopped"}
            if not self.active(record):
                return {"state": "stale", "pid": record["pid"], "log": str(self.log_file)}
            return {"state": "ready" if self.health(record) else "starting_or_unhealthy",
                    **{key: record[key] for key in ("pid", "profile", "backend", "port", "threads", "context", "gpu_layers", "started_at")},
                    "log": str(self.log_file)}

    def start(self, plan: LaunchPlan, thinking: bool = False, timeout: int = 120) -> tuple[dict, subprocess.Popen]:
        if not 1 <= timeout <= 600:
            raise ValueError("Startup timeout must be 1–600 seconds.")
        argv = plan.argv(thinking)
        with self.locked():
            old = self.read()
            if old and self.active(old):
                raise ValueError("A managed server is already running; stop it before changing profiles/backends.")
            if not port_free(plan.port):
                raise ValueError(f"Local port {plan.port} is in use; stop the external server or choose another port.")
            with os.fdopen(os.open(self.log_file, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "wb") as log:
                os.chmod(self.log_file, 0o600)
                proc = subprocess.Popen(argv, stdin=subprocess.DEVNULL, stdout=log,
                                        stderr=subprocess.STDOUT, start_new_session=True)
            try:
                # /proc/<pid>/cmdline may briefly be empty just after an exec,
                # especially when launching a shebang script. Never record a
                # partial identity; give the process a short bounded window.
                identity = None
                identity_deadline = time.monotonic() + 2
                while proc.poll() is None and time.monotonic() < identity_deadline:
                    identity = process_identity(proc.pid)
                    if identity is not None and identity.get("command"):
                        break
                    time.sleep(0.025)
                if identity is None or not identity.get("command") or proc.poll() is not None:
                    raise ValueError("Server exited before its process identity could be verified.")
                record = {"pid": proc.pid, "identity": identity, "boot_id": boot_id(),
                          "port": plan.port, "profile": plan.profile, "backend": plan.backend,
                          "threads": plan.threads, "context": plan.context,
                          "gpu_layers": plan.gpu_layers, "started_at": time.time()}
                self.write(record)
                deadline = time.monotonic() + timeout
                while time.monotonic() < deadline:
                    if proc.poll() is not None:
                        raise ValueError(f"Server exited with code {proc.returncode}; see {self.log_file}.")
                    if self.health(record) and proc.poll() is None:
                        return record, proc
                    time.sleep(0.3)
                raise ValueError(f"Server did not become healthy; see {self.log_file}.")
            except BaseException:
                # Only terminate this invocation's child. Keep a record if termination fails.
                if proc.poll() is None:
                    proc.terminate()
                    try:
                        proc.wait(timeout=8)
                    except subprocess.TimeoutExpired:
                        # This is our direct child, not a PID recovered from disk.
                        proc.kill()
                        proc.wait(timeout=5)
                self.state_file.unlink(missing_ok=True)
                raise

    def stop(self, timeout: int = 10, expected: dict | None = None) -> dict:
        with self.locked():
            record = self.read()
            if record is None:
                return {"state": "stopped"}
            if expected is not None and record != expected:
                return {"state": "unchanged"}
            if not self.active(record):
                self.state_file.unlink(missing_ok=True)
                return {"state": "stopped", "stale_record": True}
            pid = record["pid"]
            # pidfd avoids PID reuse between verification and signalling when supported.
            fd = None
            if hasattr(os, "pidfd_open") and hasattr(signal, "pidfd_send_signal"):
                try:
                    fd = os.pidfd_open(pid)
                except OSError:
                    pass
            try:
                if self.active(record):
                    if fd is not None:
                        signal.pidfd_send_signal(fd, signal.SIGTERM)
                    else:
                        os.kill(pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            finally:
                if fd is not None:
                    os.close(fd)
            deadline = time.monotonic() + timeout
            while self.active(record):
                if time.monotonic() >= deadline:
                    raise ValueError("Server did not stop gracefully; state retained, no force-kill performed.")
                time.sleep(0.2)
            self.state_file.unlink(missing_ok=True)
            return {"state": "stopped"}

    def foreground(self, plan: LaunchPlan, thinking: bool = False, timeout: int = 120) -> None:
        record, proc = self.start(plan, thinking, timeout)
        print(f"Ready at http://127.0.0.1:{plan.port}; logs: {self.log_file}. Ctrl-C to stop.", flush=True)
        try:
            code = proc.wait()
            if code and code != -signal.SIGTERM:
                raise ValueError(f"Server exited with code {code}; see {self.log_file}.")
        finally:
            self.stop(expected=record)
