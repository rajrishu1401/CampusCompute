"""
Docker container management for CampusCompute Agent
"""

import logging
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import Dict, List, Optional, Any

import docker
from docker.errors import DockerException, NotFound, APIError

logger = logging.getLogger(__name__)


class DockerManager:
    """Manage Docker containers on the agent with automatic daemon recovery"""
    
    def __init__(self, socket_url: str = "unix:///var/run/docker.sock"):
        """Initialize Docker client (non-fatal if Docker is currently stopped)"""
        self.socket_url = socket_url
        self.client: Optional[docker.DockerClient] = None
        self.api_client: Optional[docker.APIClient] = None
        self._last_start_attempt = 0.0
        self._unhealthy_since: Optional[float] = None
        
        if not self._connect():
            logger.warning("Docker daemon not reachable on startup; triggering auto-start...")
            self.start_docker_daemon()

    def _connect(self) -> bool:
        """Attempt to connect and ping the Docker daemon"""
        candidates = [self.socket_url]
        if sys.platform == "win32":
            for fallback in ("npipe:////./pipe/docker_engine", "npipe:////./pipe/dockerDesktopLinuxEngine"):
                if fallback not in candidates:
                    candidates.append(fallback)

        for url in candidates:
            try:
                client = docker.DockerClient(base_url=url, timeout=10)
                client.ping()
                self.client = client
                self.api_client = docker.APIClient(base_url=url, timeout=10)
                self.socket_url = url
                self._unhealthy_since = None
                logger.info(f"Docker client connected successfully ({url})")
                return True
            except Exception:
                continue

        try:
            client = docker.from_env(timeout=10)
            client.ping()
            self.client = client
            self.api_client = client.api
            self._unhealthy_since = None
            logger.info("Docker client connected via environment defaults")
            return True
        except Exception as e:
            self.client = None
            self.api_client = None
            logger.debug(f"Docker daemon unreachable: {e}")
            return False

    def is_docker_available(self) -> bool:
        """Check whether Docker client is currently responsive"""
        if self.client is not None:
            try:
                self.client.ping()
                self._unhealthy_since = None
                return True
            except Exception:
                self.client = None
                self.api_client = None
        return self._connect()

    def _is_docker_desktop_process_running(self) -> bool:
        """Check if Docker Desktop.exe is running in an interactive user session on Windows"""
        if sys.platform != "win32":
            return False
        try:
            res = subprocess.run(
                ["tasklist", "/FI", "IMAGENAME eq Docker Desktop.exe", "/FI", "SESSION gt 0"],
                capture_output=True,
                text=True,
                timeout=5,
                creationflags=subprocess.CREATE_NO_WINDOW
            )
            return "Docker Desktop.exe" in res.stdout
        except Exception:
            return False

    def _cleanup_poisoned_docker_processes(self, include_interactive: bool = False):
        """
        Terminate any Session-0 Docker Desktop processes (which cannot launch WSL2 and block
        Docker named pipes), or all stuck Docker Desktop processes if recovery timed out.
        """
        if sys.platform != "win32":
            return
        no_window = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        targets = ("Docker Desktop.exe", "com.docker.backend.exe")
        for img in targets:
            cmd = ["taskkill", "/F", "/IM", img] if include_interactive else [
                "taskkill", "/F", "/FI", "SESSION eq 0", "/IM", img
            ]
            try:
                res = subprocess.run(cmd, capture_output=True, text=True, timeout=10, creationflags=no_window)
                if res.returncode == 0 and "SUCCESS" in (res.stdout or ""):
                    logger.warning(f"Cleaned up stuck Docker process ({'all' if include_interactive else 'Session 0'}): {img}")
            except Exception:
                pass

    def _find_docker_desktop_exe(self) -> Optional[Path]:
        docker_exe_candidates = [
            Path(os.environ.get("ProgramFiles", r"C:\Program Files")) / "Docker" / "Docker" / "Docker Desktop.exe",
            Path(r"C:\Program Files\Docker\Docker\Docker Desktop.exe"),
        ]
        docker_which = shutil.which("Docker Desktop.exe")
        if docker_which:
            docker_exe_candidates.insert(0, Path(docker_which))
        for exe_path in docker_exe_candidates:
            if exe_path.exists():
                return exe_path
        return None

    def _ensure_windows_docker_task(self):
        """Ensure CampusComputeStartDocker exists and can start/run even when on battery power."""
        if sys.platform != "win32":
            return
        no_window = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        exe_path = self._find_docker_desktop_exe()
        if not exe_path:
            return
        try:
            # Ensure com.docker.service starts automatically at boot
            subprocess.run(
                ["sc", "config", "com.docker.service", "start=", "auto"],
                capture_output=True,
                timeout=10,
                creationflags=no_window
            )
        except Exception:
            pass

        # Update/fix battery power settings cleanly via ScheduledTasks PowerShell module
        ps_script = (
            "$t = Get-ScheduledTask -TaskName 'CampusComputeStartDocker' -ErrorAction SilentlyContinue; "
            "if ($t) { "
            "  if ($t.Settings.DisallowStartIfOnBatteries -or $t.Settings.StopIfGoingOnBatteries) { "
            "    $s = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries "
            "      -ExecutionTimeLimit ([TimeSpan]::Zero) -StartWhenAvailable; "
            "    Set-ScheduledTask -TaskName 'CampusComputeStartDocker' -Settings $s | Out-Null "
            "  } "
            "} else { "
            "  $user = (Get-CimInstance Win32_ComputerSystem -ErrorAction SilentlyContinue).UserName; "
            "  if ($user) { "
            f"    $a = New-ScheduledTaskAction -Execute '{str(exe_path)}'; "
            "    $tr = New-ScheduledTaskTrigger -AtLogOn -User $user; "
            "    $p = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive; "
            "    $s = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries "
            "      -ExecutionTimeLimit ([TimeSpan]::Zero) -StartWhenAvailable; "
            "    Register-ScheduledTask -TaskName 'CampusComputeStartDocker' -Action $a -Trigger $tr "
            "      -Principal $p -Settings $s -Force | Out-Null "
            "  } "
            "}"
        )
        try:
            subprocess.run(
                ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", ps_script],
                capture_output=True,
                timeout=15,
                creationflags=no_window
            )
        except Exception as e:
            logger.debug(f"Could not update CampusComputeStartDocker task: {e}")

    def start_docker_daemon(self) -> bool:
        """Attempt to start Docker Desktop (Windows) or dockerd (Linux)"""
        now = time.time()
        if self._unhealthy_since is None:
            self._unhealthy_since = now

        # Respect a 60s boot cooldown unless Docker Desktop is stuck for > 180s
        stuck_long = (now - self._unhealthy_since) > 180
        if (now - self._last_start_attempt) < 60 and not stuck_long:
            return False
        self._last_start_attempt = now

        if sys.platform == "win32":
            started_any = False
            no_window = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            running_as_service = os.environ.get("CAMPUSCOMPUTE_SERVICE") == "1"

            # Always kill any Session-0 Docker Desktop processes first (Session 0 cannot run WSL2
            # and holds named pipe locks that make interactive Docker Desktop fail to start).
            self._cleanup_poisoned_docker_processes(include_interactive=stuck_long)
            if stuck_long:
                self._unhealthy_since = now

            # Ensure Docker Windows service is configured & running
            try:
                subprocess.run(
                    ["sc", "start", "com.docker.service"],
                    capture_output=True,
                    timeout=10,
                    creationflags=no_window
                )
            except Exception as e:
                logger.debug(f"sc start com.docker.service failed: {e}")

            self._ensure_windows_docker_task()

            # Trigger Docker Desktop in the active interactive user session (never in Session 0!)
            if not self._is_docker_desktop_process_running():
                try:
                    res = subprocess.run(
                        ["schtasks", "/run", "/tn", "CampusComputeStartDocker"],
                        capture_output=True,
                        text=True,
                        timeout=10,
                        creationflags=no_window
                    )
                    if res.returncode == 0:
                        logger.info("Triggered CampusComputeStartDocker scheduled task to start Docker Desktop")
                        started_any = True
                    else:
                        logger.debug(f"CampusComputeStartDocker did not launch yet: {(res.stderr or res.stdout or '').strip()}")
                except Exception as e:
                    logger.debug(f"Failed running CampusComputeStartDocker: {e}")

                # Only launch Docker Desktop directly when running in an interactive user session, NEVER Session 0
                if not started_any and not running_as_service:
                    exe_path = self._find_docker_desktop_exe()
                    if exe_path:
                        try:
                            logger.info(f"Starting Docker Desktop: {exe_path}")
                            subprocess.Popen(
                                [str(exe_path)],
                                creationflags=subprocess.DETACHED_PROCESS | no_window
                            )
                            started_any = True
                        except Exception as e:
                            logger.error(f"Failed to launch Docker Desktop: {e}")
            else:
                logger.info("Docker Desktop process is running in interactive session; waiting for engine pipe...")
                started_any = True

            return started_any

        # Linux / macOS
        for cmd in (["systemctl", "start", "docker"], ["service", "docker", "start"]):
            try:
                res = subprocess.run(cmd, capture_output=True, timeout=15)
                if res.returncode == 0:
                    logger.info(f"Started Docker via {' '.join(cmd)}")
                    return True
            except Exception:
                continue
        return False

    def ensure_docker_running(self, wait_seconds: int = 0) -> bool:
        """Ensure Docker daemon is connected, starting it and optionally waiting until ready"""
        if self.is_docker_available():
            return True

        logger.warning("Docker daemon is off. Attempting to start Docker...")
        self.start_docker_daemon()

        if wait_seconds <= 0:
            return self.is_docker_available()

        deadline = time.time() + wait_seconds
        while time.time() < deadline:
            time.sleep(3)
            if self._connect():
                logger.info("[SUCCESS] Docker daemon is now ready")
                return True
        logger.error(f"Docker daemon did not become ready within {wait_seconds}s")
        return False
    
    def get_docker_version(self) -> str:
        """Get Docker engine version"""
        try:
            if not self.is_docker_available():
                return "starting..." if self._is_docker_desktop_process_running() else "offline"
            version_info = self.client.version()
            return version_info.get('Version', 'unknown')
        except Exception as e:
            logger.debug(f"Failed to get Docker version: {e}")
            return "offline"
    
    def create_container(
        self,
        container_name: str,
        image: str,
        cpu_cores: int,
        ram_bytes: int,
        disk_bytes: int,
        environment: Optional[Dict[str, str]] = None,
        ports: Optional[List[int]] = None,
        command: Optional[str] = None,
    ) -> Dict[str, Any]:
        """
        Create a new Docker container with resource limits, safe capabilities, and published ports
        """
        try:
            if not self.ensure_docker_running(wait_seconds=90):
                raise RuntimeError("Docker daemon is not running and failed to start automatically")

            # Pull image if not exists
            logger.info(f"Pulling image: {image}")
            self.client.images.pull(image)

            # Publish all image EXPOSE ports plus any explicitly requested ports
            port_bindings: Dict[str, Any] = {}
            for p in (ports or []):
                try:
                    port_int = int(p)
                    if 1 <= port_int <= 65535:
                        port_bindings[f"{port_int}/tcp"] = None
                except (TypeError, ValueError):
                    pass

            # Keep /tmp tmpfs safely within RAM budget so tmpfs does not trigger OOM kills
            safe_tmpfs_bytes = min(
                disk_bytes or (512 * 1024 * 1024),
                max(128 * 1024 * 1024, (ram_bytes or (512 * 1024 * 1024)) // 2)
            )
            
            # Create container with resource limits
            logger.info(f"Creating container: {container_name} (ports={list(port_bindings.keys())})")
            create_kwargs: Dict[str, Any] = {
                'image': image,
                'name': container_name,
                'detach': True,
                'tty': True,
                'stdin_open': True,
                'environment': environment or {},
                'cpu_count': cpu_cores,
                'mem_limit': ram_bytes,
                'tmpfs': {'/tmp': f'size={safe_tmpfs_bytes}'},
                # Allow common service capabilities (nginx/postgres/redis/apt) while blocking privilege escalation
                'cap_drop': ['ALL'],
                'cap_add': [
                    'CHOWN',
                    'SETUID',
                    'SETGID',
                    'DAC_OVERRIDE',
                    'NET_BIND_SERVICE',
                    'FOWNER',
                    'KILL',
                    'AUDIT_WRITE',
                ],
                'security_opt': ['no-new-privileges:true'],
                'network_mode': 'bridge',
                'publish_all_ports': True,
                'auto_remove': False,
            }
            if port_bindings:
                create_kwargs['ports'] = port_bindings
            if command and command.strip():
                create_kwargs['command'] = command.strip()

            container = self.client.containers.create(**create_kwargs)
            
            # Start container
            container.start()
            container.reload()
            port_mappings = self._extract_port_mappings(container)
            logger.info(f"Container started: {container.id[:12]} (ports={port_mappings})")
            
            return {
                'container_id': container.id,
                'container_name': container_name,
                'status': 'running',
                'image': image,
                'port_mappings': port_mappings,
            }
            
        except Exception as e:
            logger.error(f"Failed to create container: {e}")
            raise

    @staticmethod
    def _extract_port_mappings(container) -> Dict[str, int]:
        """Extract {container_port_str: host_port_int} from Docker container attrs"""
        mappings: Dict[str, int] = {}
        try:
            ports_dict = (container.attrs or {}).get('NetworkSettings', {}).get('Ports') or {}
            for key, bindings in ports_dict.items():
                if not bindings:
                    continue
                c_port = str(key).split('/')[0]
                for binding in bindings:
                    host_port = binding.get('HostPort') if isinstance(binding, dict) else None
                    if host_port and str(host_port).isdigit():
                        mappings[c_port] = int(host_port)
                        break
        except Exception as e:
            logger.debug(f"Could not parse container ports: {e}")
        return mappings

    def get_container_ports(self, container_id: str) -> Dict[str, int]:
        """Inspect a container and return its published container_port -> host_port mappings"""
        try:
            if not self.is_docker_available():
                return {}
            container = self.client.containers.get(container_id)
            container.reload()
            return self._extract_port_mappings(container)
        except Exception as e:
            logger.debug(f"Failed to inspect container ports for {container_id[:12]}: {e}")
            return {}

    def get_container_bridge_ip(self, container_id: str) -> Optional[str]:
        """Get container internal bridge IP address if available"""
        try:
            if not self.is_docker_available():
                return None
            container = self.client.containers.get(container_id)
            container.reload()
            ip = (container.attrs or {}).get('NetworkSettings', {}).get('IPAddress')
            return ip or None
        except Exception:
            return None
    
    def stop_container(self, container_id: str, timeout: int = 10) -> bool:
        """Stop a running container"""
        try:
            if not self.ensure_docker_running(wait_seconds=30):
                return False
            container = self.client.containers.get(container_id)
            container.stop(timeout=timeout)
            logger.info(f"Container stopped: {container_id[:12]}")
            return True
            
        except NotFound:
            logger.warning(f"Container not found: {container_id}")
            return False
            
        except Exception as e:
            logger.error(f"Failed to stop container: {e}")
            return False
    
    def delete_container(self, container_id: str, force: bool = False) -> bool:
        """Delete a container"""
        try:
            if not self.ensure_docker_running(wait_seconds=30):
                return False
            container = self.client.containers.get(container_id)
            container.remove(force=force)
            logger.info(f"Container deleted: {container_id[:12]}")
            return True
            
        except NotFound:
            logger.warning(f"Container not found: {container_id}")
            return False
            
        except Exception as e:
            logger.error(f"Failed to delete container: {e}")
            return False
    
    def restart_container(self, container_id: str, timeout: int = 10) -> bool:
        """Restart a container"""
        try:
            if not self.ensure_docker_running(wait_seconds=90):
                return False
            container = self.client.containers.get(container_id)
            container.restart(timeout=timeout)
            logger.info(f"Container restarted: {container_id[:12]}")
            return True
            
        except NotFound:
            logger.warning(f"Container not found: {container_id}")
            return False
            
        except Exception as e:
            logger.error(f"Failed to restart container: {e}")
            return False
    
    def get_container_status(self, container_id: str) -> Optional[str]:
        """Get container status"""
        try:
            if not self.is_docker_available():
                return None
            container = self.client.containers.get(container_id)
            return container.status
            
        except NotFound:
            return None
            
        except Exception as e:
            logger.error(f"Failed to get container status: {e}")
            return None
    
    def list_containers(self, all: bool = False) -> List[Dict[str, Any]]:
        """List all containers on this agent"""
        try:
            if not self.is_docker_available():
                return []
            containers = self.client.containers.list(all=all)
            
            return [
                {
                    'container_id': c.id,
                    'name': c.name,
                    'status': c.status,
                    'image': c.image.tags[0] if c.image.tags else 'unknown',
                }
                for c in containers
            ]
            
        except Exception as e:
            logger.error(f"Failed to list containers: {e}")
            return []

    def get_running_campuscompute_containers(self) -> Optional[List[Dict[str, Any]]]:
        """
        Return all currently running CampusCompute containers (^container-<userId>-<ts>$)
        plus their port mappings, or None if Docker daemon is currently unreachable.
        """
        if not self.is_docker_available():
            return None
        try:
            running = self.client.containers.list(all=False)
            results: List[Dict[str, Any]] = []
            for c in running:
                name = (c.name or "").lstrip("/")
                if not re.match(r"^container-\d+-\d+$", name):
                    continue
                results.append({
                    'container_id': c.id,
                    'name': name,
                    'image': c.image.tags[0] if c.image.tags else 'unknown',
                    'port_mappings': self._extract_port_mappings(c),
                })
            return results
        except Exception as e:
            logger.debug(f"Failed to inspect running CampusCompute containers: {e}")
            return None
    
    def get_container_stats(self, container_id: str) -> Optional[Dict[str, Any]]:
        """Get real-time container resource usage"""
        try:
            container = self.client.containers.get(container_id)
            stats = container.stats(stream=False)
            
            # Calculate CPU percentage
            cpu_delta = stats['cpu_stats']['cpu_usage']['total_usage'] - \
                       stats['precpu_stats']['cpu_usage']['total_usage']
            system_delta = stats['cpu_stats']['system_cpu_usage'] - \
                          stats['precpu_stats']['system_cpu_usage']
            cpu_percent = (cpu_delta / system_delta) * 100.0 if system_delta > 0 else 0.0
            
            # Memory usage
            mem_usage = stats['memory_stats'].get('usage', 0)
            mem_limit = stats['memory_stats'].get('limit', 0)
            mem_percent = (mem_usage / mem_limit) * 100.0 if mem_limit > 0 else 0.0
            
            return {
                'cpu_percent': cpu_percent,
                'memory_bytes': mem_usage,
                'memory_percent': mem_percent,
                'network_rx_bytes': stats['networks']['eth0']['rx_bytes'],
                'network_tx_bytes': stats['networks']['eth0']['tx_bytes'],
            }
            
        except Exception as e:
            logger.error(f"Failed to get container stats: {e}")
            return None
    
    def cleanup_stopped_containers(self) -> int:
        """Remove all stopped containers"""
        try:
            containers = self.client.containers.list(
                filters={'status': 'exited'}
            )
            
            count = 0
            for container in containers:
                container.remove()
                count += 1
            
            logger.info(f"Cleaned up {count} stopped containers")
            return count
            
        except Exception as e:
            logger.error(f"Failed to cleanup containers: {e}")
            return 0

    def cleanup_campuscompute_containers(self, tracked_ids: Optional[List[str]] = None) -> int:
        """
        Stop and force-remove all CampusCompute-managed Docker containers on this host
        (tracked containers + any container matching ^container-<userId>-<timestamp>$).
        Leaves unrelated user containers untouched.
        """
        if not self.is_docker_available():
            return 0

        removed = 0
        seen_ids = set()
        tracked_set = set(tracked_ids or [])

        try:
            containers = self.client.containers.list(all=True)
            for container in containers:
                name = (container.name or "").lstrip("/")
                is_cc = (
                    container.id in tracked_set
                    or bool(re.match(r"^container-\d+-\d+$", name))
                )
                if not is_cc:
                    continue
                seen_ids.add(container.id)
                try:
                    logger.info(f"Removing CampusCompute container {name} ({container.id[:12]})...")
                    container.remove(force=True)
                    removed += 1
                except Exception as ce:
                    logger.warning(f"Failed to remove container {name}: {ce}")

            # Remove any remaining tracked IDs not returned in list
            for cid in tracked_set - seen_ids:
                try:
                    c = self.client.containers.get(cid)
                    c.remove(force=True)
                    removed += 1
                except Exception:
                    pass
        except Exception as e:
            logger.error(f"Error cleaning up CampusCompute containers: {e}")

        logger.info(f"Cleaned up {removed} CampusCompute container(s) on device")
        return removed


if __name__ == "__main__":
    # Test Docker manager
    logging.basicConfig(level=logging.INFO)
    
    dm = DockerManager()
    print(f"Docker version: {dm.get_docker_version()}")
    
    # List containers
    containers = dm.list_containers(all=True)
    print(f"\nContainers: {len(containers)}")
    for c in containers:
        print(f"  - {c['name']}: {c['status']}")
