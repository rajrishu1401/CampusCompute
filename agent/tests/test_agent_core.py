import sys
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import MagicMock, patch

# Allow direct imports from agent/src matching runtime behavior
AGENT_SRC = Path(__file__).resolve().parent.parent / "src"
if str(AGENT_SRC) not in sys.path:
    sys.path.insert(0, str(AGENT_SRC))

from system_monitor import SystemMonitor
from tunnel_manager import TunnelManager
import updater


class TestSystemMonitor(unittest.TestCase):
    def setUp(self):
        self.monitor = SystemMonitor()

    def test_is_resource_available_accepts_healthy_windows_headroom(self):
        with patch.object(self.monitor, "get_cpu_info", return_value={"total_cores": 8, "current_load_percent": 35.0}), \
             patch.object(self.monitor, "get_memory_info", return_value={
                 "total_bytes": 16 * 1024**3,
                 "available_bytes": 512 * 1024**2,
                 "used_bytes": 15 * 1024**3,
                 "used_percent": 93.0,
             }):
            self.assertTrue(self.monitor.is_resource_available(2, 2 * 1024**3))

    def test_is_resource_available_rejects_excess_cpu_or_ram_or_saturation(self):
        with patch.object(self.monitor, "get_cpu_info", return_value={"total_cores": 4, "current_load_percent": 20.0}), \
             patch.object(self.monitor, "get_memory_info", return_value={
                 "total_bytes": 8 * 1024**3,
                 "available_bytes": 4 * 1024**3,
                 "used_bytes": 4 * 1024**3,
                 "used_percent": 50.0,
             }):
            self.assertFalse(self.monitor.is_resource_available(6, 1 * 1024**3))
            self.assertFalse(self.monitor.is_resource_available(2, 16 * 1024**3))

        with patch.object(self.monitor, "get_cpu_info", return_value={"total_cores": 8, "current_load_percent": 98.0}), \
             patch.object(self.monitor, "get_memory_info", return_value={
                 "total_bytes": 16 * 1024**3,
                 "available_bytes": 8 * 1024**3,
                 "used_bytes": 8 * 1024**3,
                 "used_percent": 50.0,
             }):
            self.assertFalse(self.monitor.is_resource_available(1, 1 * 1024**3))


class TestUpdaterHelpers(unittest.TestCase):
    def test_version_parsing_and_comparison(self):
        self.assertEqual(updater.parse_version("v1.3.5"), (1, 3, 5))
        self.assertTrue(updater.is_newer_version("1.3.6", "1.3.5"))
        self.assertTrue(updater.is_newer_version("1.4.0", "1.3.9"))
        self.assertFalse(updater.is_newer_version("1.3.5", "1.3.5"))
        self.assertFalse(updater.is_newer_version("1.2.9", "1.3.5"))

    def test_derive_http_base_url(self):
        self.assertEqual(
            updater.derive_http_base_url("wss://campuscompute-api.onrender.com/ws/agent"),
            "https://campuscompute-api.onrender.com",
        )
        self.assertEqual(
            updater.derive_http_base_url("ws://localhost:8080/ws/agent/"),
            "http://localhost:8080",
        )


class TestTunnelManager(unittest.TestCase):
    def test_resolve_target_prefers_explicit_or_published_port(self):
        mock_dm = MagicMock()
        mock_dm.get_container_ports.return_value = {"80": 32768}
        tm = TunnelManager(mock_dm)

        self.assertEqual(tm._resolve_target("cid-1", 80, host_port=9090), ("127.0.0.1", 9090))
        self.assertEqual(tm._resolve_target("cid-1", 80), ("127.0.0.1", 32768))

    def test_resolve_target_raises_when_unmapped_on_windows(self):
        mock_dm = MagicMock()
        mock_dm.get_container_ports.return_value = {}
        tm = TunnelManager(mock_dm)

        with patch.object(sys, "platform", "win32"):
            with self.assertRaises(RuntimeError):
                tm._resolve_target("cid-1", 5432)


if __name__ == "__main__":
    unittest.main()
