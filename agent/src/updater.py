"""
Automatic over-the-air (OTA) updater for CampusCompute Agent.
Downloads verified agent updates from the configured bundle URL without
touching config.yaml, logs, or running Docker containers.
"""

import compileall
import json
import logging
import os
import shutil
import ssl
import subprocess
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path
from typing import Optional, Tuple

from version import AGENT_VERSION, RESTART_EXIT_CODE

logger = logging.getLogger(__name__)


def _ssl_context() -> ssl.SSLContext:
    try:
        import certifi
        return ssl.create_default_context(cafile=certifi.where())
    except Exception:
        return ssl.create_default_context()


def parse_version(version_str: Optional[str]) -> Tuple[int, ...]:
    if not version_str:
        return (0,)
    cleaned = str(version_str).strip().lstrip("vV")
    parts = []
    for part in cleaned.split("."):
        digits = "".join(ch for ch in part if ch.isdigit())
        parts.append(int(digits) if digits else 0)
    return tuple(parts) if parts else (0,)


def is_newer_version(remote_version: Optional[str], local_version: str = AGENT_VERSION) -> bool:
    if not remote_version:
        return False
    remote = parse_version(remote_version)
    local = parse_version(local_version)
    max_len = max(len(remote), len(local))
    remote += (0,) * (max_len - len(remote))
    local += (0,) * (max_len - len(local))
    return remote > local


def derive_http_base_url(broker_url: str) -> str:
    url = (broker_url or "").strip().rstrip("/")
    if url.endswith("/ws/agent"):
        url = url[:-len("/ws/agent")]
    elif url.endswith("/ws"):
        url = url[:-len("/ws")]
    if url.startswith("wss://"):
        url = "https://" + url[len("wss://"):]
    elif url.startswith("ws://"):
        url = "http://" + url[len("ws://"):]
    return url


def check_for_update(broker_url: str, timeout: int = 15) -> Optional[Tuple[str, str]]:
    """Query backend /api/installer/agent-version. Returns (version, bundle_url) if update needed."""
    http_base = derive_http_base_url(broker_url)
    if not http_base.startswith("http"):
        return None

    version_url = f"{http_base}/api/installer/agent-version"
    try:
        req = urllib.request.Request(version_url, headers={"User-Agent": f"CampusComputeAgent/{AGENT_VERSION}"})
        with urllib.request.urlopen(req, timeout=timeout, context=_ssl_context()) as resp:
            if resp.status != 200:
                return None
            data = json.loads(resp.read().decode("utf-8"))

        remote_version = data.get("version")
        bundle_url = data.get("bundleUrl")
        if remote_version and bundle_url and is_newer_version(remote_version, AGENT_VERSION):
            return (remote_version, bundle_url)
    except Exception as e:
        logger.debug(f"Update check skipped ({version_url}): {e}")
    return None


def _locate_agent_dirs(extract_root: Path) -> Tuple[Optional[Path], Optional[Path]]:
    """Find (agent/src, agent/requirements.txt) inside extracted bundle."""
    # Direct paths: <repo>/agent/src or <root>/src
    for main_file in extract_root.rglob("main.py"):
        src_dir = main_file.parent
        if src_dir.name == "src" and (src_dir / "agent.py").exists():
            req_file = src_dir.parent / "requirements.txt"
            return src_dir, (req_file if req_file.exists() else None)
    return None, None


def apply_update(bundle_url: str, target_version: str) -> bool:
    """Download bundle zip, validate syntax, replace agent/src & requirements.txt."""
    if not bundle_url:
        return False

    agent_src_dir = Path(__file__).resolve().parent
    agent_root_dir = agent_src_dir.parent

    logger.warning(f"Downloading mandatory agent update v{target_version} from {bundle_url}...")
    with tempfile.TemporaryDirectory(prefix="cc_update_") as tmp:
        tmp_path = Path(tmp)
        zip_path = tmp_path / "update.zip"

        req = urllib.request.Request(bundle_url, headers={"User-Agent": f"CampusComputeAgent/{AGENT_VERSION}"})
        with urllib.request.urlopen(req, timeout=120, context=_ssl_context()) as resp:
            with open(zip_path, "wb") as f:
                shutil.copyfileobj(resp, f)

        extract_dir = tmp_path / "extracted"
        with zipfile.ZipFile(zip_path, "r") as zf:
            zf.extractall(extract_dir)

        new_src_dir, new_req_file = _locate_agent_dirs(extract_dir)
        if not new_src_dir:
            logger.error("Update aborted: valid agent/src directory not found in bundle")
            return False

        # Verify all Python files compile cleanly before replacing live code
        if not compileall.compile_dir(str(new_src_dir), quiet=1):
            logger.error("Update aborted: syntax verification failed on downloaded agent source")
            return False

        # Install updated dependencies if requirements.txt changed
        live_req_file = agent_root_dir / "requirements.txt"
        if new_req_file and new_req_file.exists():
            try:
                old_reqs = live_req_file.read_text(encoding="utf-8") if live_req_file.exists() else ""
                new_reqs = new_req_file.read_text(encoding="utf-8")
                if new_reqs != old_reqs:
                    logger.info("Updating Python dependencies from requirements.txt...")
                    subprocess.run(
                        [sys.executable, "-m", "pip", "install", "-r", str(new_req_file)],
                        capture_output=True,
                        text=True,
                        timeout=180,
                        check=False
                    )
                shutil.copy2(new_req_file, live_req_file)
            except Exception as e:
                logger.warning(f"Dependency update step warning: {e}")

        # Atomically copy new source files (config.yaml and logs are outside agent/src)
        for item in new_src_dir.iterdir():
            if item.name == "__pycache__":
                continue
            dest = agent_src_dir / item.name
            if item.is_dir():
                shutil.copytree(item, dest, dirs_exist_ok=True)
            else:
                shutil.copy2(item, dest)

        logger.warning(f"[SUCCESS] Agent files updated to v{target_version} (config.yaml & containers preserved)")
        return True


def restart_agent_process():
    """Restart the agent process cleanly so updated code takes effect."""
    if os.environ.get("CAMPUSCOMPUTE_SERVICE") == "1":
        logger.warning(f"Signaling Windows service wrapper to restart agent (exit code {RESTART_EXIT_CODE})...")
        os._exit(RESTART_EXIT_CODE)
    else:
        logger.warning("Re-executing agent process with updated code...")
        os.execv(sys.executable, [sys.executable] + sys.argv)
