"""
System resource monitoring for CampusCompute Agent
"""

import psutil
import platform
import logging
import socket
from typing import Dict, Any, Optional
from datetime import datetime

logger = logging.getLogger(__name__)


class SystemMonitor:
    """Monitor system resources (CPU, RAM, disk)"""
    
    def __init__(self):
        self.boot_time = datetime.fromtimestamp(psutil.boot_time())
    
    def get_cpu_info(self) -> Dict[str, Any]:
        """Get CPU information and current load"""
        cpu_percent = psutil.cpu_percent(interval=1, percpu=False)
        cpu_count = psutil.cpu_count(logical=True)
        cpu_freq = psutil.cpu_freq()
        
        return {
            'total_cores': cpu_count,
            'current_load_percent': cpu_percent,
            'frequency_mhz': cpu_freq.current if cpu_freq else 0,
        }
    
    def get_memory_info(self) -> Dict[str, Any]:
        """Get memory (RAM) information"""
        mem = psutil.virtual_memory()
        
        return {
            'total_bytes': mem.total,
            'available_bytes': mem.available,
            'used_bytes': mem.used,
            'used_percent': mem.percent,
        }
    
    def get_disk_info(self) -> Dict[str, Any]:
        """Get disk information"""
        disk = psutil.disk_usage('/')
        
        return {
            'total_bytes': disk.total,
            'available_bytes': disk.free,
            'used_bytes': disk.used,
            'used_percent': disk.percent,
        }
    
    def get_network_info(self) -> Dict[str, Any]:
        """Get network information"""
        net_io = psutil.net_io_counters()
        
        return {
            'bytes_sent': net_io.bytes_sent,
            'bytes_recv': net_io.bytes_recv,
            'packets_sent': net_io.packets_sent,
            'packets_recv': net_io.packets_recv,
        }
    
    def get_local_ip(self) -> Optional[str]:
        """Determine the primary LAN IP address of this host without sending traffic"""
        try:
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            try:
                s.connect(("8.8.8.8", 80))
                ip = s.getsockname()[0]
                if ip and not ip.startswith("127."):
                    return ip
            finally:
                s.close()
        except Exception:
            pass
        try:
            ip = socket.gethostbyname(socket.gethostname())
            if ip and not ip.startswith("127."):
                return ip
        except Exception:
            pass
        return None

    def get_system_info(self) -> Dict[str, Any]:
        """Get general system information"""
        return {
            'platform': platform.system(),
            'platform_release': platform.release(),
            'platform_version': platform.version(),
            'architecture': platform.machine(),
            'processor': platform.processor(),
            'boot_time': self.boot_time.isoformat(),
        }
    
    def get_all_metrics(self) -> Dict[str, Any]:
        """Get all system metrics in one call"""
        return {
            'timestamp': datetime.utcnow().isoformat(),
            'cpu': self.get_cpu_info(),
            'memory': self.get_memory_info(),
            'disk': self.get_disk_info(),
            'network': self.get_network_info(),
            'system': self.get_system_info(),
        }
    
    def is_resource_available(self, cpu_cores: int, ram_bytes: int) -> bool:
        """Check if requested resources are within host hardware limits and safe headroom"""
        cpu_info = self.get_cpu_info()
        mem_info = self.get_memory_info()

        # Check physical hardware bounds (scheduler already enforces org/device quota)
        if cpu_cores > cpu_info['total_cores']:
            logger.warning(
                f"Requested {cpu_cores} CPU cores exceeds host total {cpu_info['total_cores']}"
            )
            return False

        if ram_bytes > mem_info['total_bytes']:
            logger.warning(
                f"Requested {ram_bytes / (1024**3):.2f} GB RAM exceeds host total "
                f"{mem_info['total_bytes'] / (1024**3):.2f} GB"
            )
            return False

        # Reject only under severe CPU saturation
        if cpu_info['current_load_percent'] > 95:
            logger.warning(
                f"Host CPU severely loaded ({cpu_info['current_load_percent']:.1f}% > 95%)"
            )
            return False

        # On Windows/WSL2 Docker Desktop, mem.available reflects host cache/VM reservation while
        # Docker mem_limit is a cgroup ceiling (not pre-allocated RAM). Require minimal headroom (256 MB).
        min_headroom_bytes = 256 * 1024 * 1024
        if mem_info['available_bytes'] < min_headroom_bytes:
            logger.warning(
                f"Host critically low on available RAM: "
                f"{mem_info['available_bytes'] / (1024**2):.0f} MB available (< 256 MB headroom)"
            )
            return False

        return True


if __name__ == "__main__":
    # Test system monitor
    monitor = SystemMonitor()
    metrics = monitor.get_all_metrics()
    
    print("=== System Metrics ===")
    print(f"CPU Cores: {metrics['cpu']['total_cores']}")
    print(f"CPU Load: {metrics['cpu']['current_load_percent']}%")
    print(f"RAM Total: {metrics['memory']['total_bytes'] / (1024**3):.2f} GB")
    print(f"RAM Used: {metrics['memory']['used_percent']}%")
    print(f"Disk Total: {metrics['disk']['total_bytes'] / (1024**3):.2f} GB")
    print(f"Disk Used: {metrics['disk']['used_percent']}%")
    print(f"Platform: {metrics['system']['platform']} {metrics['system']['platform_release']}")
