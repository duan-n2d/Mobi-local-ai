"""Local-only HTTP client, no dependencies or cloud fallback."""
from __future__ import annotations
import json
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, build_opener, ProxyHandler, HTTPRedirectHandler


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise ValueError("Local API redirected; refusing to forward user data.")


class LocalClient:
    def __init__(self, port: int = 8080, timeout: int = 300):
        if not 1 <= port <= 65535:
            raise ValueError("Invalid port")
        self.base = f"http://127.0.0.1:{port}"
        self.timeout = timeout
        self.opener = build_opener(ProxyHandler({}), NoRedirect())

    def request(self, path: str, payload: dict | None = None) -> dict:
        if path not in {"/health", "/v1/models", "/v1/chat/completions"}:
            raise ValueError("Unsupported API path.")
        body = None if payload is None else json.dumps(payload).encode("utf-8")
        req = Request(self.base + path, data=body, headers={"Content-Type": "application/json"})
        try:
            with self.opener.open(req, timeout=self.timeout) as response:
                result = json.load(response)
        except HTTPError as exc:
            raise ValueError(f"Local server returned HTTP {exc.code}: {exc.read(500).decode(errors='replace')}") from exc
        except URLError as exc:
            raise ValueError(f"Cannot connect to local server {self.base}; start it first: {exc.reason}") from exc
        if not isinstance(result, dict):
            raise ValueError("Unexpected response from local server.")
        return result

    def active_model(self) -> str:
        data = self.request("/v1/models").get("data", [])
        if not data:
            raise ValueError("No loaded model.")
        return data[0]["id"]

    def complete(self, messages: list[dict], max_tokens: int = 256, temperature: float = 0.4) -> tuple[str, dict]:
        if not 1 <= max_tokens <= 1024:
            raise ValueError("max_tokens must be between 1 and 1024.")
        result = self.request("/v1/chat/completions", {
            "model": self.active_model(), "messages": messages, "stream": False,
            "temperature": temperature, "max_tokens": max_tokens
        })
        try:
            return result["choices"][0]["message"].get("content") or "", result
        except (KeyError, IndexError, TypeError) as exc:
            raise ValueError("Malformed completion response.") from exc

    def benchmark(self, runs: int = 3, max_tokens: int = 128) -> list[dict]:
        if not 1 <= runs <= 10:
            raise ValueError("Runs must be 1–10.")
        results = []
        for i in range(runs):
            start = time.monotonic()
            _, result = self.complete([{"role": "user", "content": "Explain in Vietnamese how a data warehouse differs from a data lake. Give three examples."}], max_tokens, 0.0)
            elapsed = time.monotonic() - start
            count = result.get("usage", {}).get("completion_tokens")
            results.append({"run": i + 1, "wall_seconds": round(elapsed, 3),
                            "completion_tokens": count,
                            "end_to_end_tokens_per_second": round(count / elapsed, 2) if count is not None and elapsed > 0 else None,
                            "server_timings": result.get("timings")})
        return results
