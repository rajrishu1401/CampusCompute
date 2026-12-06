"""
Tunnel Manager for CampusCompute Agent.
Provides:
1. Instant HTTPS Quick Tunnels (via cloudflared) for any HTTP/WebSocket service port
2. Raw TCP-over-WebSocket port forwarding for databases, SSH, and custom TCP workloads
"""

import asyncio
import base64
import json
import logging
import os
import platform
import re
import shutil
import subprocess
import sys
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Callable, Dict, Optional, Tuple

logger = logging.getLogger(__name__)

TRYCLOUDFLARE_RE = re.compile(r"https://[a-zA-Z0-9-]+\.trycloudflare\.com")


class TunnelManager:
    """Manages per-container HTTP quick tunnels and raw TCP-over-WebSocket tunnels."""

    def __init__(self, docker_manager, base_dir: Optional[Path] = None):
        self.docker_manager = docker_manager
        self.base_dir = base_dir or Path(__file__).resolve().parent.parent
        self.bin_dir = self.base_dir / "bin"
        self.http_tunnels: Dict[Tuple[str, int], Dict[str, Any]] = {}
        self.tcp_tunnels: Dict[str, Dict[str, Any]] = {}

    def _resolve_target(self, container_id: str, container_port: int, host_port: Optional[int] = None) -> Tuple[str, int]:
        """Resolve reachable (host, port) on the agent machine for the container port."""
        if host_port:
            return "127.0.0.1", int(host_port)

        port_map = self.docker_manager.get_container_ports(container_id)
        mapped = port_map.get(str(container_port))
        if mapped:
            return "127.0.0.1", int(mapped)

        if sys.platform != "win32":
            bridge_ip = self.docker_manager.get_container_bridge_ip(container_id)
            if bridge_ip:
                return bridge_ip, int(container_port)

        raise RuntimeError(
            f"Port {container_port} is not published on this host. "
            f"Include {container_port} in Exposed Ports when creating the container."
        )

    def _ensure_cloudflared(self) -> str:
        """Locate installed cloudflared binary or download it automatically to agent/bin."""
        found = shutil.which("cloudflared")
        if found:
            return found

        exe_name = "cloudflared.exe" if sys.platform == "win32" else "cloudflared"
        local_bin = self.bin_dir / exe_name
        if local_bin.exists() and local_bin.stat().st_size > 1_000_000:
            return str(local_bin)

        self.bin_dir.mkdir(parents=True, exist_ok=True)
        machine = platform.machine().lower()
        if sys.platform == "win32":
            url = "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe"
        elif "aarch64" in machine or "arm64" in machine:
            url = "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64"
        else:
            url = "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64"

        tmp_path = local_bin.with_suffix(".tmp")
        logger.info(f"Downloading cloudflared binary from {url}...")
        req = urllib.request.Request(url, headers={"User-Agent": "CampusComputeAgent/1.3"})
        with urllib.request.urlopen(req, timeout=60) as resp, open(tmp_path, "wb") as out:
            shutil.copyfileobj(resp, out)
        os.replace(tmp_path, local_bin)
        if sys.platform != "win32":
            os.chmod(local_bin, 0o755)
        logger.info(f"Downloaded cloudflared to {local_bin}")
        return str(local_bin)

    async def start_http_tunnel(
        self,
        container_id: str,
        container_port: int,
        host_port: Optional[int] = None,
    ) -> str:
        """Start (or reuse) a cloudflared HTTPS quick tunnel pointing to the container port."""
        key = (container_id, int(container_port))
        existing = self.http_tunnels.get(key)
        if existing:
            proc = existing.get("process")
            if proc and proc.returncode is None and existing.get("url"):
                return existing["url"]
            self.http_tunnels.pop(key, None)

        target_host, target_port = await asyncio.to_thread(
            self._resolve_target, container_id, int(container_port), host_port
        )
        cf_bin = await asyncio.to_thread(self._ensure_cloudflared)

        creationflags = getattr(subprocess, "CREATE_NO_WINDOW", 0) if sys.platform == "win32" else 0
        proc = await asyncio.create_subprocess_exec(
            cf_bin,
            "tunnel",
            "--no-autoupdate",
            "--url",
            f"http://{target_host}:{target_port}",
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.STDOUT,
            creationflags=creationflags,
        )

        found_url: Optional[str] = None
        registered = False
        lines_seen = []
        try:
            async def _read_until_ready():
                nonlocal found_url, registered
                while proc.stdout:
                    raw = await proc.stdout.readline()
                    if not raw:
                        break
                    line = raw.decode("utf-8", errors="replace").strip()
                    if line:
                        lines_seen.append(line)
                    if not found_url:
                        match = TRYCLOUDFLARE_RE.search(line)
                        if match:
                            found_url = match.group(0)
                    if found_url and ("Registered tunnel connection" in line or "Initial protocol" in line):
                        registered = True
                        return

            await asyncio.wait_for(_read_until_ready(), timeout=35)
        except asyncio.TimeoutError:
            pass

        if not found_url:
            if proc.returncode is None:
                try:
                    proc.terminate()
                except Exception:
                    pass
            tail = " | ".join(lines_seen[-5:]) if lines_seen else "no output"
            raise RuntimeError(f"Failed to obtain Cloudflare Quick Tunnel URL ({tail})")

        # Drain remaining output asynchronously so cloudflared never blocks on pipe buffer
        async def _drain():
            try:
                while proc.stdout and proc.returncode is None:
                    line = await proc.stdout.readline()
                    if not line:
                        break
            except Exception:
                pass

        drain_task = asyncio.create_task(_drain())

        # Wait until Cloudflare edge DNS propagates via DoH (1.1.1.1) without poisoning OS DNS cache
        await asyncio.to_thread(self._wait_for_doh_dns, found_url, 15)

        self.http_tunnels[key] = {
            "process": proc,
            "url": found_url,
            "drain_task": drain_task,
        }
        logger.info(f"Started quick tunnel for {container_id[:12]}:{container_port} -> {found_url} (registered={registered})")
        return found_url

    @staticmethod
    def _wait_for_doh_dns(tunnel_url: str, max_wait_seconds: int = 15):
        """Poll 1.1.1.1 DoH until the quick tunnel hostname resolves so browsers do not cache NXDOMAIN."""
        import time
        hostname = urllib.parse.urlparse(tunnel_url).hostname
        if not hostname:
            return
        doh_url = f"https://1.1.1.1/dns-query?name={urllib.parse.quote(hostname)}&type=A"
        deadline = time.time() + max_wait_seconds
        while time.time() < deadline:
            try:
                req = urllib.request.Request(doh_url, headers={"Accept": "application/dns-json"})
                with urllib.request.urlopen(req, timeout=3) as resp:
                    payload = json.loads(resp.read().decode("utf-8"))
                    if payload.get("Answer"):
                        time.sleep(1.5)
                        return
            except Exception:
                pass
            time.sleep(1.0)

    def get_container_tunnels(self, container_id: str) -> Dict[str, str]:
        """Return currently live {port_str: url} for a container."""
        live: Dict[str, str] = {}
        for (cid, port), info in list(self.http_tunnels.items()):
            if cid != container_id:
                continue
            proc = info.get("process")
            if proc and proc.returncode is None and info.get("url"):
                live[str(port)] = info["url"]
            else:
                self.http_tunnels.pop((cid, port), None)
        return live

    async def stop_http_tunnel(self, container_id: str, container_port: int):
        """Stop quick tunnel for a specific container port."""
        info = self.http_tunnels.pop((container_id, int(container_port)), None)
        if not info:
            return
        proc = info.get("process")
        drain_task = info.get("drain_task")
        if drain_task and not drain_task.done():
            drain_task.cancel()
        if proc and proc.returncode is None:
            try:
                proc.terminate()
                await asyncio.wait_for(proc.wait(), timeout=3)
            except Exception:
                try:
                    proc.kill()
                except Exception:
                    pass

    async def open_tcp_tunnel(
        self,
        tunnel_id: str,
        container_id: str,
        container_port: int,
        host_port: Optional[int],
        on_data: Callable[[str, str], Any],
        on_close: Callable[[str, str], Any],
    ):
        """Open raw TCP stream to container port and bridge chunks to broker WebSocket."""
        try:
            target_host, target_port = await asyncio.to_thread(
                self._resolve_target, container_id, int(container_port), host_port
            )
            reader, writer = await asyncio.wait_for(
                asyncio.open_connection(target_host, target_port), timeout=8
            )
        except Exception as e:
            logger.warning(f"TCP tunnel {tunnel_id} connect failed: {e}")
            await on_close(tunnel_id, str(e))
            return

        async def _pump_to_broker():
            try:
                while True:
                    chunk = await reader.read(16384)
                    if not chunk:
                        await on_close(tunnel_id, "Container closed connection")
                        break
                    b64 = base64.b64encode(chunk).decode("ascii")
                    await on_data(tunnel_id, b64)
            except asyncio.CancelledError:
                pass
            except Exception as e:
                await on_close(tunnel_id, str(e))
            finally:
                await self.close_tcp_tunnel(tunnel_id)

        task = asyncio.create_task(_pump_to_broker())
        self.tcp_tunnels[tunnel_id] = {
            "container_id": container_id,
            "reader": reader,
            "writer": writer,
            "task": task,
        }
        logger.info(f"TCP tunnel {tunnel_id} connected -> {target_host}:{target_port}")

    async def send_tcp_data(self, tunnel_id: str, b64_data: str):
        info = self.tcp_tunnels.get(tunnel_id)
        if not info:
            return
        writer: asyncio.StreamWriter = info["writer"]
        try:
            raw = base64.b64decode(b64_data)
            writer.write(raw)
            await writer.drain()
        except Exception as e:
            logger.debug(f"TCP tunnel {tunnel_id} write error: {e}")
            await self.close_tcp_tunnel(tunnel_id)

    async def close_tcp_tunnel(self, tunnel_id: str):
        info = self.tcp_tunnels.pop(tunnel_id, None)
        if not info:
            return
        task = info.get("task")
        if task and not task.done() and task is not asyncio.current_task():
            task.cancel()
        writer = info.get("writer")
        if writer:
            try:
                writer.close()
                await writer.wait_closed()
            except Exception:
                pass

    async def stop_container_tunnels(self, container_id: str):
        """Close all HTTP quick tunnels and TCP tunnels associated with a container."""
        http_keys = [k for k in list(self.http_tunnels.keys()) if k[0] == container_id]
        for cid, port in http_keys:
            await self.stop_http_tunnel(cid, port)

        tcp_keys = [tid for tid, info in list(self.tcp_tunnels.items()) if info.get("container_id") == container_id]
        for tid in tcp_keys:
            await self.close_tcp_tunnel(tid)

    async def stop_all(self):
        for cid, port in list(self.http_tunnels.keys()):
            await self.stop_http_tunnel(cid, port)
        for tid in list(self.tcp_tunnels.keys()):
            await self.close_tcp_tunnel(tid)
